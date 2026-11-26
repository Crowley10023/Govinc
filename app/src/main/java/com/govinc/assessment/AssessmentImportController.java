package com.govinc.assessment;

import com.govinc.assessment.docimport.DocumentAnalyzer;
import com.govinc.assessment.docimport.ImportJobService;
import com.govinc.assessment.docimport.ImportProposal;
import com.govinc.assessment.docimport.ProposalRules;
import com.govinc.authorization.AuthorizationService;
import com.govinc.catalog.SecurityCatalog;
import com.govinc.maturity.MaturityAnswer;
import com.govinc.user.User;

import jakarta.persistence.Column;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.i18n.LocaleContextHolder;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.util.*;
import java.util.concurrent.RejectedExecutionException;

/**
 * HTTP entry point for the "import answers from document" feature.
 *
 * <p>The controller deliberately performs <b>no database access of its own</b>.
 * All reads go through {@link AssessmentImportService} and all writes go
 * through the standard {@link AssessmentController#saveAnswer} /
 * {@link AssessmentController#saveComment} endpoints, so the import inherits
 * exactly the same persistence, authorization, inheritance and SSE-broadcast
 * behaviour as the manual UI.</p>
 *
 * <p>Endpoints:</p>
 * <ul>
 *   <li>{@code POST /assessment/{id}/import/upload} - accepts a multipart
 *       file. If it is a Govinc Excel export, answers + comments are written
 *       back row-by-row and the response carries {@code matched / written /
 *       skipped} counts that the modal renders verbatim. Otherwise the document is analysed by the AI in a
 *       background job and the response carries the {@code jobId}.</li>
 *   <li>{@code GET /assessment/{id}/import/jobs/{jobId}} - progress of the job and, when it is done, the
 *       per-control proposals with the result summary and notices.</li>
 *   <li>{@code POST /assessment/{id}/import/jobs/{jobId}/cancel} - cancels a running job.</li>
 *   <li>{@code POST /assessment/{id}/import/apply} - applies acknowledged
 *       proposals via the same per-row write path. Existing answers and comments are kept unless
 *       {@code overwrite} is true.</li>
 * </ul>
 */
@RestController
@RequestMapping("/assessment/{id}/import")
public class AssessmentImportController {

    private static final Logger log = LoggerFactory.getLogger(AssessmentImportController.class);

    /** Length of the comment column; longer comments are cut with an ellipsis instead of failing the write. */
    private static final int MAX_COMMENT_LENGTH = commentColumnLength();

    @Autowired private AssessmentImportService importService;
    @Autowired private ImportJobService jobService;
    @Autowired private AuthorizationService authorizationService;
    @Autowired private AssessmentSseService assessmentSseService;
    @Autowired private AssessmentController assessmentController;
    @Autowired private com.govinc.i18n.Messages msg;

    private static int commentColumnLength() {
        try {
            Column column = AssessmentControlAnswer.class.getDeclaredField("comment").getAnnotation(Column.class);
            return column != null && column.length() > 0 ? column.length() : 4096;
        } catch (ReflectiveOperationException | RuntimeException e) {
            return 4096;
        }
    }

    // ── Upload + propose ──────────────────────────────────────────────────

    @PostMapping(path = "/upload")
    public ResponseEntity<?> upload(@PathVariable Long id,
                                    @RequestParam("file") MultipartFile file) {
        if (!authorizationService.canAnswerAssessment(id)) {
            return ResponseEntity.status(403).body(Map.of("error", msg.getOrDefault("srv.common.forbidden", "Forbidden")));
        }
        if (!importService.assessmentExists(id)) {
            return ResponseEntity.status(404).body(Map.of("error", msg.getOrDefault("srv.assessment.notFound", "Assessment not found")));
        }
        SecurityCatalog catalog = importService.loadCatalogForAssessment(id);
        if (catalog == null) {
            return ResponseEntity.badRequest().body(Map.of(
                    "error", msg.getOrDefault("srv.assessment.import.noCatalog", "Assessment has no catalog or maturity model attached.")));
        }

        // Round-trip path: when the user uploads the workbook produced by the
        // assessment Excel export, write the answers/comments back verbatim
        // without a proposal review step.
        try {
            AssessmentImportService.ExportImportData exportData =
                    importService.parseExportForAssessment(id, file);
            if (exportData.detected) {
                ImportSummary summary = applyExportRows(id, exportData.rows);
                try {
                    assessmentSseService.broadcast(id, "import",
                            Map.of("answers", summary.answers,
                                   "comments", summary.comments));
                } catch (Exception ignored) { /* SSE is best-effort */ }
                log.info("[import] excel apply for assessment {} -> rows={}, matched={}, written={}, skipped={}",
                        id, exportData.totalRows, exportData.rows.size(),
                        summary.answers, summary.skipped);
                Map<String, Object> body = new LinkedHashMap<>();
                body.put("ok", true);
                body.put("directApply", true);
                body.put("fileName", file.getOriginalFilename());
                // Counters surfaced to the modal:
                //   rows     - non-empty data rows in the workbook
                //   matched  - rows that resolved to a unique catalog control + maturity answer
                //   written  - rows actually persisted via saveAnswer/saveComment
                //   skipped  - matched - written (writes that returned non-"ok")
                body.put("rows", exportData.totalRows);
                body.put("matched", exportData.rows.size());
                body.put("written", summary.answers);
                body.put("skipped", summary.skipped);
                body.put("comments", summary.comments);
                body.put("totalRows", exportData.totalRows);
                // backwards-compat aliases
                body.put("answers", summary.answers);
                body.put("applied", summary.answers);
                return ResponseEntity.ok(body);
            }
        } catch (Exception e) {
            // Failure here means the workbook was not a Govinc export - fall
            // through to the AI analysis rather than aborting the upload.
            log.debug("[import] export-format probe failed for assessment {}: {}", id, e.getMessage());
        }

        try {
            if (file.isEmpty()) {
                return ResponseEntity.badRequest().body(Map.of("error", msg.getOrDefault("srv.assessment.import.noFile", "No file uploaded.")));
            }
            ImportJobService.Job job = jobService.start(id, ownerKey(), file.getOriginalFilename(), file.getBytes(),
                    importService.controlsOf(catalog), importService.answersOf(catalog), importService.existingOf(id),
                    LocaleContextHolder.getLocale());
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("ok", true);
            body.put("directApply", false);
            body.put("async", true);
            body.put("jobId", job.id);
            body.put("fileName", file.getOriginalFilename());
            body.put("totalControls", job.totalControls);
            return ResponseEntity.accepted().body(body);
        } catch (RejectedExecutionException busy) {
            return ResponseEntity.status(429).body(Map.of(
                    "error", msg.getOrDefault("srv.assessment.import.busy", "Too many analyses are running. Please try again in a few minutes.")));
        } catch (IOException e) {
            return ResponseEntity.badRequest().body(Map.of("error", e.getMessage()));
        }
    }

    // ── Background job: progress, result, cancel ─────────────────────────

    @GetMapping(path = "/jobs/{jobId}")
    public ResponseEntity<?> job(@PathVariable Long id, @PathVariable String jobId) {
        ImportJobService.Job job = authorizedJob(id, jobId);
        if (job == null) return notFound();

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("ok", true);
        body.put("jobId", job.id);
        body.put("state", job.state.name());
        body.put("fileName", job.fileName);
        body.put("totalControls", job.totalControls);
        body.put("controlsDone", job.controlsDone);
        body.put("controlsFailed", job.controlsFailed);
        body.put("batchesDone", job.batchesDone);
        body.put("batchesTotal", job.batchesTotal);
        if (job.state == ImportJobService.State.FAILED) {
            body.put("errorCode", job.errorCode);
            body.put("error", job.errorMessage);
        }
        DocumentAnalyzer.Result result = job.result;
        if (job.state == ImportJobService.State.DONE && result != null) {
            body.put("summary", summaryJson(result.summary()));
            body.put("notices", result.notices().stream().map(n -> Map.of("code", n.code(), "message", n.message())).toList());
            body.put("proposals", result.proposals().stream().map(this::toJson).toList());
            body.put("maturityAnswers", maturityAnswers(id));
        }
        return ResponseEntity.ok(body);
    }

    @PostMapping(path = "/jobs/{jobId}/cancel")
    public ResponseEntity<?> cancel(@PathVariable Long id, @PathVariable String jobId) {
        ImportJobService.Job job = authorizedJob(id, jobId);
        if (job == null) return notFound();
        jobService.cancel(job);
        return ResponseEntity.ok(Map.of("ok", true));
    }

    private ImportJobService.Job authorizedJob(Long assessmentId, String jobId) {
        if (!authorizationService.canAnswerAssessment(assessmentId)) return null;
        ImportJobService.Job job = jobService.get(jobId);
        if (job == null || !Objects.equals(job.assessmentId, assessmentId) || !job.ownerKey.equals(ownerKey())) return null;
        return job;
    }

    private ResponseEntity<?> notFound() {
        return ResponseEntity.status(404).body(Map.of("error", msg.getOrDefault("srv.assessment.import.jobNotFound", "The analysis was not found or has expired.")));
    }

    private String ownerKey() {
        User user = authorizationService.getCurrentUser();
        return user != null && user.getId() != null ? "user:" + user.getId() : "anonymous";
    }

    private List<Map<String, Object>> maturityAnswers(Long assessmentId) {
        List<Map<String, Object>> answers = new ArrayList<>();
        SecurityCatalog catalog = importService.loadCatalogForAssessment(assessmentId);
        if (catalog == null) return answers;
        for (MaturityAnswer ma : catalog.getMaturityModel().getMaturityAnswers()) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", ma.getId());
            m.put("name", ma.getAnswer());
            m.put("rating", ma.getRating());
            answers.add(m);
        }
        answers.sort(Comparator.comparingInt(m -> (int) m.get("rating")));
        return answers;
    }

    // ── Apply acknowledged proposals ──────────────────────────────────────

    /**
     * Body schema:
     * <pre>{ "overwrite": false, "items": [ { "controlId": 1, "answerId": 2, "comment": "..." }, ... ] }</pre>
     * An item without {@code answerId} applies only its comment. Existing answers and comments are kept unless
     * {@code overwrite} is true.
     */
    @PostMapping(path = "/apply")
    public ResponseEntity<?> apply(@PathVariable Long id, @RequestBody Map<String, Object> body) {
        if (!authorizationService.canAnswerAssessment(id)) {
            return ResponseEntity.status(403).body(Map.of("error", msg.getOrDefault("srv.common.forbidden", "Forbidden")));
        }
        if (!importService.assessmentExists(id)) {
            return ResponseEntity.status(404).body(Map.of("error", msg.getOrDefault("srv.assessment.notFound", "Assessment not found")));
        }
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> items = (List<Map<String, Object>>) body.get("items");
        if (items == null || items.isEmpty()) {
            return ResponseEntity.badRequest().body(Map.of("error", msg.getOrDefault("srv.assessment.import.noItems", "No items to apply.")));
        }
        boolean overwrite = Boolean.TRUE.equals(body.get("overwrite"));
        Map<Long, DocumentAnalyzer.Existing> existing = overwrite ? Map.of() : importService.existingOf(id);

        ImportSummary s = new ImportSummary();
        int matched = 0;
        for (Map<String, Object> item : items) {
            Long controlId = toLong(item.get("controlId"));
            Long answerId  = toLong(item.get("answerId"));
            String comment = item.get("comment") == null ? null : String.valueOf(item.get("comment"));
            if (controlId != null && answerId != null) matched++;

            boolean filtered = false;
            DocumentAnalyzer.Existing current = controlId == null ? null : existing.get(controlId);
            if (current != null) {
                if (current.answerId() != null && answerId != null) { answerId = null; filtered = true; }
                if (current.comment() != null && !current.comment().isBlank() && comment != null && !comment.isBlank()) { comment = null; filtered = true; }
            }
            boolean nothingLeft = answerId == null && (comment == null || comment.isBlank());
            if (nothingLeft && filtered) { s.kept++; continue; }
            writeOneRow(id, controlId, answerId, comment, s);
        }
        try {
            assessmentSseService.broadcast(id, "import",
                    Map.of("applied", s.answers, "comments", s.comments, "skipped", s.skipped));
        } catch (Exception ignored) { /* SSE is best-effort */ }

        Map<String, Object> resp = new LinkedHashMap<>();
        resp.put("ok", true);
        resp.put("matched", matched);
        resp.put("written", s.answers);
        resp.put("skipped", s.skipped);
        resp.put("kept", s.kept);
        resp.put("comments", s.comments);
        // backwards-compat alias
        resp.put("applied", s.answers);
        return ResponseEntity.ok(resp);
    }

    // ── Shared write path: delegate to the standard AssessmentController ──

    /**
     * Writes back all rows resolved from a Govinc Excel re-import by
     * delegating each row to the same controller methods the manual UI
     * uses ({@code POST /{id}/answer} and
     * {@code PUT /{id}/control/{cid}/comment}). The import therefore
     * inherits exactly the persistence, authorization, inheritance and
     * SSE-broadcast behaviour of the regular write path.
     *
     * <p><b>Override flag policy:</b> the import passes {@code isOverride=null}
     * so {@link AssessmentController#saveAnswer} preserves whatever flag the
     * row already has. Re-importing therefore cannot flip a control's
     * "taken over from org service" status - only its answer and comment
     * values are touched.</p>
     */
    private ImportSummary applyExportRows(Long id,
                                          List<AssessmentImportService.ExportRow> rows) {
        ImportSummary s = new ImportSummary();
        for (AssessmentImportService.ExportRow r : rows) {
            writeOneRow(id, r.controlId, r.answerId, r.comment, s);
        }
        return s;
    }

    /**
     * Persists one (controlId, answerId, comment) tuple via the standard
     * AssessmentController endpoints and updates {@code s}. No direct
     * repository access - the controller does not own any JPA dependencies.
     * Without an answer only the comment is written; comments that exceed the column are
     * truncated with an ellipsis.
     */
    private void writeOneRow(Long assessmentId, Long controlId, Long answerId,
                             String comment, ImportSummary s) {
        boolean hasComment = comment != null && !comment.isBlank();
        if (controlId == null || (answerId == null && !hasComment)) { s.skipped++; return; }

        if (answerId != null) {
            // 1) Answer - isOverride=null preserves the existing override flag,
            //    so the import never alters "taken over" status.
            String res;
            try {
                res = assessmentController.saveAnswer(assessmentId, controlId, answerId, null);
            } catch (Exception e) {
                log.warn("[import] saveAnswer failed for assessment {} control {}: {}",
                        assessmentId, controlId, e.toString());
                res = "fail";
            }
            if (!"ok".equals(res)) { s.skipped++; return; }
            s.answers++;
        }

        // 2) Comment - only when non-blank. We never blank existing comments.
        if (hasComment) {
            String cres;
            try {
                cres = assessmentController.saveComment(assessmentId, controlId,
                        Map.of("comment", ProposalRules.truncate(comment, MAX_COMMENT_LENGTH)));
            } catch (Exception e) {
                log.warn("[import] saveComment failed for assessment {} control {}: {}",
                        assessmentId, controlId, e.toString());
                cres = "fail";
            }
            if ("ok".equals(cres)) s.comments++;
            else if (answerId == null) s.skipped++;
        }
    }

    private static final class ImportSummary {
        int answers;
        int comments;
        int skipped;
        int kept;
    }

    // ── Helpers ───────────────────────────────────────────────────────────

    private Map<String, Object> summaryJson(DocumentAnalyzer.Summary s) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("total", s.total());
        m.put("answeredHigh", s.answeredHigh());
        m.put("answeredLow", s.answeredLow());
        m.put("commentOnly", s.commentOnly());
        m.put("notCovered", s.notCovered());
        m.put("failed", s.failed());
        m.put("withResultPercent", s.withResultPercent());
        m.put("documentChars", s.documentChars());
        m.put("analysedChars", s.analysedChars());
        m.put("analysedPercent", s.analysedPercent());
        m.put("pages", s.pages());
        m.put("mode", s.mode());
        m.put("chunks", s.chunks());
        m.put("batches", s.batches());
        m.put("retriedControls", s.retriedControls());
        return m;
    }

    private Map<String, Object> toJson(ImportProposal p) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("controlId", p.controlId);
        m.put("controlName", p.controlName);
        m.put("controlReference", p.controlReference);
        m.put("proposedAnswerId", p.proposedAnswerId);
        m.put("proposedAnswerName", p.proposedAnswerName);
        m.put("proposedRating", p.proposedRating);
        m.put("comment", p.comment);
        m.put("evidence", p.evidence);
        m.put("confidence", p.confidence);
        m.put("status", p.status.name());
        m.put("quoteStatus", p.quoteStatus.name());
        m.put("failureReason", p.failureReason);
        m.put("existingAnswerId", p.existingAnswerId);
        m.put("existingAnswerName", p.existingAnswerName);
        m.put("existingComment", p.existingComment);
        return m;
    }

    private Long toLong(Object o) {
        if (o == null) return null;
        if (o instanceof Number n) return n.longValue();
        try { return Long.parseLong(String.valueOf(o).trim()); }
        catch (NumberFormatException e) { return null; }
    }
}
