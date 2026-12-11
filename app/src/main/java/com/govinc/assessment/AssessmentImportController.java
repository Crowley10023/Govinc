package com.govinc.assessment;

import com.govinc.assessment.docimport.DocumentAnalyzer;
import com.govinc.assessment.docimport.ImportJobService;
import com.govinc.assessment.docimport.ProposalRules;
import com.govinc.assessment.docimport.SourceUpdateEngine;
import com.govinc.assessment.docimport.SourceUpdateSettings;
import com.govinc.assessment.docimport.UpdateResult;
import com.govinc.authorization.AuthorizationService;
import com.govinc.catalog.SecurityCatalog;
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
 * HTTP entry point for the "update answers from documents" feature (CR-002, reworked by CR-008 point 1).
 *
 * <p>Endpoints:</p>
 * <ul>
 *   <li>{@code POST /assessment/{id}/import/upload} - accepts one or several files (form field {@code file}, repeated;
 *       up to {@code app.ai.import.max-files}). A single Govinc Excel export is written back row by row and the response
 *       carries {@code matched / written / skipped} counts (round trip, unchanged). Every other upload starts a background
 *       update run ({@link SourceUpdateEngine}) and the response carries the {@code jobId}; a Govinc Excel export among
 *       several files is rejected.</li>
 *   <li>{@code GET /assessment/{id}/import/jobs/{jobId}} - progress per file and, when the run is done, the result list
 *       (per control: unchanged / answer changed / comment updated / conflict / skipped / rewrite rejected / failed, with the
 *       log note) and the counts.</li>
 *   <li>{@code POST /assessment/{id}/import/jobs/{jobId}/cancel} - cancels a running job.</li>
 *   <li>{@code POST /assessment/{id}/import/jobs/{jobId}/undo} - "Undo this run": restores the previous answers and comments
 *       of the controls the run changed (and that were not edited since).</li>
 *   <li>{@code POST /assessment/{id}/import/apply} - legacy CR-002 endpoint that writes acknowledged proposals through the
 *       standard answer / comment endpoints. The UI no longer uses it (AI runs write directly and offer an undo); it is kept
 *       with its rules unchanged for API compatibility.</li>
 * </ul>
 * The internet run lives in {@link AssessmentWebUpdateController}.
 */
@RestController
@RequestMapping("/assessment/{id}/import")
public class AssessmentImportController {

    private static final Logger log = LoggerFactory.getLogger(AssessmentImportController.class);

    /** Length of the comment column; longer comments are cut with an ellipsis instead of failing the write. */
    private static final int MAX_COMMENT_LENGTH = commentColumnLength();

    @Autowired private AssessmentImportService importService;
    @Autowired private ImportJobService jobService;
    @Autowired private SourceUpdateSettings updateSettings;
    @Autowired private AssessmentSourceUpdateStore updateStore;
    @Autowired private AuthorizationService authorizationService;
    @Autowired private AssessmentSseService assessmentSseService;
    @Autowired private AssessmentController assessmentController;
    @Autowired private com.govinc.i18n.Messages msg;

    private static int commentColumnLength() {
        try {
            Column column = AssessmentControlAnswer.class.getDeclaredField("comment").getAnnotation(Column.class);
            return column != null && column.length() > 0 ? column.length() : AssessmentControlAnswer.COMMENT_MAX_LENGTH;
        } catch (ReflectiveOperationException | RuntimeException e) {
            return AssessmentControlAnswer.COMMENT_MAX_LENGTH;
        }
    }

    // ── Upload + propose ──────────────────────────────────────────────────

    @PostMapping(path = "/upload")
    public ResponseEntity<?> upload(@PathVariable Long id,
                                    @RequestParam("file") List<MultipartFile> files) {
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
        if (files == null || files.isEmpty()) {
            return ResponseEntity.badRequest().body(Map.of("error", msg.getOrDefault("srv.assessment.import.noFile", "No file uploaded.")));
        }
        if (files.size() > updateSettings.maxFiles()) {
            return ResponseEntity.badRequest().body(Map.of("error", msg.getOrDefault("srv.assessment.import.tooManyFiles",
                    "At most {0} documents can be analysed in one run.", updateSettings.maxFiles())));
        }
        long totalBytes = files.stream().mapToLong(MultipartFile::getSize).sum();
        if (totalBytes > updateSettings.maxTotalBytes()) {
            return ResponseEntity.badRequest().body(Map.of("error", msg.getOrDefault("srv.assessment.import.tooBig",
                    "The documents are too large: at most {0} MB in total.", updateSettings.maxTotalBytes() / (1024 * 1024))));
        }

        // A Govinc Excel export is a separate path: it is written back as it is, without an AI run
        if (files.size() > 1) {
            for (MultipartFile candidate : files) {
                if (isGovincExport(id, candidate)) {
                    return ResponseEntity.badRequest().body(Map.of("error", msg.getOrDefault("srv.assessment.import.excelInMulti",
                            "{0} is a Govinc Excel export. Import it separately, not together with other documents.", String.valueOf(candidate.getOriginalFilename()))));
                }
            }
        }
        MultipartFile file = files.get(0);

        // Round-trip path: when the user uploads the workbook produced by the
        // assessment Excel export, write the answers/comments back verbatim
        // without a proposal review step.
        if (files.size() == 1) {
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
        }

        try {
            for (MultipartFile candidate : files) {
                if (candidate.isEmpty()) {
                    return ResponseEntity.badRequest().body(Map.of("error", msg.getOrDefault("srv.assessment.import.noFile", "No file uploaded.")));
                }
            }
            if (!updateStore.isOpen(id)) {
                return ResponseEntity.status(409).body(Map.of("error", msg.getOrDefault("srv.assessment.import.notOpen",
                        "Answers can only be updated while the assessment is open.")));
            }
            List<SourceUpdateEngine.SourceFile> sources = new ArrayList<>();
            List<String> names = new ArrayList<>();
            for (MultipartFile candidate : files) {
                String name = candidate.getOriginalFilename() == null || candidate.getOriginalFilename().isBlank() ? "document" : candidate.getOriginalFilename();
                names.add(name);
                sources.add(new SourceUpdateEngine.SourceFile(name, candidate.getBytes()));
            }
            ImportJobService.Job job = jobService.startDocuments(starter(),
                    new SourceUpdateEngine.RunRequest(id, LocaleContextHolder.getLocale(), importService.controlsOf(catalog), importService.answersOf(catalog)),
                    sources);
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("ok", true);
            body.put("directApply", false);
            body.put("async", true);
            body.put("jobId", job.id);
            body.put("kind", job.kind);
            body.put("fileName", file.getOriginalFilename());
            body.put("files", names);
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

        Map<String, Object> body = jobBody(job);
        return ResponseEntity.ok(body);
    }

    static Map<String, Object> jobBody(ImportJobService.Job job) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("ok", true);
        body.put("jobId", job.id);
        body.put("kind", job.kind);
        body.put("state", job.state.name());
        body.put("fileName", job.fileName);
        body.put("totalControls", job.totalControls);
        body.put("percent", job.percent());
        List<Map<String, Object>> files = new ArrayList<>();
        for (ImportJobService.FileProgress f : job.files) {
            Map<String, Object> file = new LinkedHashMap<>();
            file.put("name", f.name);
            file.put("state", f.state);
            file.put("done", f.done);
            file.put("total", f.total);
            if (f.errorCode != null) {
                file.put("errorCode", f.errorCode);
                file.put("error", f.errorMessage);
            }
            files.add(file);
        }
        body.put("files", files);
        if (job.state == ImportJobService.State.FAILED) {
            body.put("errorCode", job.errorCode);
            body.put("error", job.errorMessage);
        }
        UpdateResult result = job.result;
        if (result != null && (job.state == ImportJobService.State.DONE || job.state == ImportJobService.State.CANCELLED)) {
            UpdateResult.Summary s = result.summary();
            Map<String, Object> summary = new LinkedHashMap<>();
            summary.put("total", s.total());
            summary.put("answerChanged", s.answerChanged());
            summary.put("commentUpdated", s.commentUpdated());
            summary.put("conflict", s.conflict());
            summary.put("unchanged", s.unchanged());
            summary.put("skipped", s.skipped());
            summary.put("changedMeanwhile", s.changedMeanwhile());
            summary.put("rewriteRejected", s.rewriteRejected());
            summary.put("failed", s.failed());
            summary.put("written", s.written());
            body.put("summary", summary);
            body.put("sourcesUsed", result.sourcesUsed);
            body.put("searches", result.searches);
            body.put("cancelled", result.cancelled);
            body.put("canUndo", result.canUndo());
            body.put("notices", result.notices.stream().map(n -> Map.of("code", n.code(), "message", n.message())).toList());
            List<Map<String, Object>> controls = new ArrayList<>();
            for (UpdateResult.ControlResult c : result.controls) {
                Map<String, Object> control = new LinkedHashMap<>();
                control.put("controlId", c.controlId);
                control.put("controlName", c.controlName);
                control.put("controlReference", c.controlReference);
                control.put("status", c.status.name());
                control.put("written", c.written);
                control.put("oldAnswerName", c.oldAnswerName);
                control.put("newAnswerName", c.newAnswerName);
                control.put("logNote", c.logNote);
                control.put("reason", c.reason);
                control.put("restored", c.restored());
                controls.add(control);
            }
            body.put("results", controls);
            UpdateResult.Undo undo = result.undo();
            if (undo != null) {
                body.put("undo", Map.of("restored", undo.restored(), "skipped", undo.skipped(), "failed", undo.failed()));
            }
        }
        return body;
    }

    @PostMapping(path = "/jobs/{jobId}/cancel")
    public ResponseEntity<?> cancel(@PathVariable Long id, @PathVariable String jobId) {
        ImportJobService.Job job = authorizedJob(id, jobId);
        if (job == null) return notFound();
        jobService.cancel(job);
        return ResponseEntity.ok(Map.of("ok", true));
    }

    /** "Undo this run": restores the previous answers and comments of the controls the run changed (not edited since). */
    @PostMapping(path = "/jobs/{jobId}/undo")
    public ResponseEntity<?> undo(@PathVariable Long id, @PathVariable String jobId) {
        ImportJobService.Job job = authorizedJob(id, jobId);
        if (job == null) return notFound();
        UpdateResult.Undo undo = jobService.undo(job);
        if (undo == null) {
            return ResponseEntity.status(409).body(Map.of("error", msg.getOrDefault("srv.assessment.sources.undo.nothing",
                    "There is nothing to undo: the run is still running, changed nothing or was undone already.")));
        }
        Map<String, Object> body = new LinkedHashMap<>(jobBody(job));
        body.put("restored", undo.restored());
        body.put("skipped", undo.skipped());
        body.put("failed", undo.failed());
        return ResponseEntity.ok(body);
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

    private ImportJobService.Starter starter() {
        User user = authorizationService.getCurrentUser();
        return new ImportJobService.Starter(ownerKey(), user == null ? null : user.getId(), user == null ? null : user.getEmail());
    }

    /** True when the upload is a workbook produced by the Govinc Excel export (cheap probe, never throws). */
    private boolean isGovincExport(Long assessmentId, MultipartFile file) {
        try {
            return importService.parseExportForAssessment(assessmentId, file).detected;
        } catch (Exception e) {
            return false;
        }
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

    private Long toLong(Object o) {
        if (o == null) return null;
        if (o instanceof Number n) return n.longValue();
        try { return Long.parseLong(String.valueOf(o).trim()); }
        catch (NumberFormatException e) { return null; }
    }
}
