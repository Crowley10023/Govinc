package com.govinc.assessment;

import com.govinc.assessment.docimport.ImportJobService;
import com.govinc.assessment.docimport.PeopleDirectory;
import com.govinc.assessment.docimport.SourceUpdateEngine;
import com.govinc.authorization.AuthorizationService;
import com.govinc.catalog.SecurityCatalog;
import com.govinc.user.User;
import com.govinc.util.OpenAIUtil;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.i18n.LocaleContextHolder;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.RejectedExecutionException;

/**
 * "Check internet" (CR-008 section 1.4): an update run whose source is a web search about the assessed party. ADMIN and
 * ISM only, only with a provider that has web search enabled, manual only. The progress, the result list and the undo are
 * served by {@link AssessmentImportController} (same job model).
 *
 * <ul>
 *   <li>{@code GET /assessment/{id}/import/web/info} - whether the search is available (and why not), the current values of
 *       the attributes the dialog offers.</li>
 *   <li>{@code POST /assessment/{id}/import/web} - starts the run for the chosen attributes and the free text line.</li>
 * </ul>
 */
@RestController
@RequestMapping("/assessment/{id}/import/web")
public class AssessmentWebUpdateController {

    /** Maximum length of the free text line. */
    public static final int FREE_TEXT_MAX = 200;

    @Autowired private AssessmentImportService importService;
    @Autowired private ImportJobService jobService;
    @Autowired private SourceUpdateEngine engine;
    @Autowired private AssessmentSourceUpdateStore updateStore;
    @Autowired private PeopleDirectory peopleDirectory;
    @Autowired private OpenAIUtil openAIUtil;
    @Autowired private AuthorizationService authorizationService;
    @Autowired private com.govinc.i18n.Messages msg;

    private boolean allowed(Long id) {
        return authorizationService.isInformationSecurityManager() && authorizationService.canAnswerAssessment(id);
    }

    private ResponseEntity<?> error(int status, String key, String fallback, Object... args) {
        return ResponseEntity.status(status).body(Map.of("error", msg.getOrDefault(key, fallback, args)));
    }

    private OpenAIUtil.WebSearchStatus status() {
        OpenAIUtil.WebSearchStatus status = openAIUtil.webSearchStatus();
        return status == null ? OpenAIUtil.WebSearchStatus.NO_PROVIDER : status;
    }

    private String reason(OpenAIUtil.WebSearchStatus status) {
        return switch (status) {
            case AVAILABLE -> null;
            case NO_PROVIDER -> msg.getOrDefault("srv.ai.notConfigured",
                    "No AI provider is configured. Ask an administrator to configure and activate one under Configuration > AI.");
            case NOT_ENABLED -> msg.getOrDefault("srv.assessment.web.status.notEnabled",
                    "Web search is not switched on for the active AI provider. An administrator can enable \"Supports web search\" for a provider with a web search tool under Configuration > AI.");
            case PROVIDER_UNSUPPORTED -> msg.getOrDefault("srv.assessment.web.status.unsupported",
                    "The active AI provider type has no web search support (OpenAI and Anthropic have). Activate such a provider under Configuration > AI.");
        };
    }

    @GetMapping("/info")
    public ResponseEntity<?> info(@PathVariable Long id) {
        if (!allowed(id)) return error(403, "srv.common.forbidden", "Forbidden");
        if (!importService.assessmentExists(id)) return error(404, "srv.assessment.notFound", "Assessment not found");
        OpenAIUtil.WebSearchStatus status = status();
        AssessmentImportService.WebSubjectData subject = importService.webSubjectOf(id);
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("ok", true);
        body.put("supported", status == OpenAIUtil.WebSearchStatus.AVAILABLE);
        body.put("status", status.name());
        body.put("reason", reason(status));
        body.put("open", updateStore.isOpen(id));
        body.put("orgUnit", subject.orgUnit());
        body.put("assessmentName", subject.assessmentName());
        body.put("freeTextMax", FREE_TEXT_MAX);
        return ResponseEntity.ok(body);
    }

    /** Body: {@code { "useOrgUnit": true, "useAssessmentName": false, "freeText": "..." }}. */
    @PostMapping
    public ResponseEntity<?> start(@PathVariable Long id, @RequestBody Map<String, Object> request) {
        if (!allowed(id)) return error(403, "srv.common.forbidden", "Forbidden");
        if (!importService.assessmentExists(id)) return error(404, "srv.assessment.notFound", "Assessment not found");
        SecurityCatalog catalog = importService.loadCatalogForAssessment(id);
        if (catalog == null) {
            return error(400, "srv.assessment.import.noCatalog", "Assessment has no catalog or maturity model attached.");
        }
        if (!updateStore.isOpen(id)) {
            return error(409, "srv.assessment.import.notOpen", "Answers can only be updated while the assessment is open.");
        }
        OpenAIUtil.WebSearchStatus status = status();
        if (status != OpenAIUtil.WebSearchStatus.AVAILABLE) {
            return ResponseEntity.status(409).body(Map.of("error", reason(status), "status", status.name()));
        }

        boolean useOrgUnit = Boolean.TRUE.equals(request.get("useOrgUnit"));
        boolean useAssessmentName = Boolean.TRUE.equals(request.get("useAssessmentName"));
        String freeText = request.get("freeText") == null ? "" : String.valueOf(request.get("freeText")).strip();
        if (freeText.length() > FREE_TEXT_MAX) {
            return error(400, "srv.assessment.web.freeText.tooLong", "The search term is too long (at most {0} characters).", FREE_TEXT_MAX);
        }
        if (freeText.matches("(?s).*[\\p{Cntrl}].*")) {
            return error(400, "srv.assessment.web.freeText.lineBreak", "The search term must be a single line of text.");
        }
        PeopleDirectory.Violation violation = peopleDirectory.snapshot().violation(freeText);
        if (violation == PeopleDirectory.Violation.EMAIL) {
            return error(400, "srv.assessment.web.freeText.email", "The search term must not contain an e-mail address.");
        }
        if (violation == PeopleDirectory.Violation.PERSON) {
            return error(400, "srv.assessment.web.freeText.person", "The search term must not contain the name of a person.");
        }
        AssessmentImportService.WebSubjectData data = importService.webSubjectOf(id);
        if (useOrgUnit && data.orgUnit() == null) {
            return error(400, "srv.assessment.web.subject.noOrgUnit", "This assessment has no org unit to search for.");
        }
        if (useAssessmentName && data.assessmentName() == null) {
            return error(400, "srv.assessment.web.subject.noName", "This assessment has no name to search for.");
        }
        if (!useOrgUnit && !useAssessmentName && freeText.isEmpty()) {
            return error(400, "srv.assessment.web.subject.required", "Choose at least one attribute or enter a search term.");
        }
        if (engine.searchesLeftToday() <= 0) {
            return error(429, "srv.assessment.web.limit.day",
                    "The daily limit of web searches has been reached. Try again tomorrow or ask an administrator to raise the limit.");
        }

        SourceUpdateEngine.WebSubject subject = new SourceUpdateEngine.WebSubject(
                useOrgUnit ? data.orgUnit() : null, useAssessmentName ? data.assessmentName() : null, freeText.isEmpty() ? null : freeText);
        List<String> attributes = new ArrayList<>();
        if (useOrgUnit) attributes.add("ORG_UNIT");
        if (useAssessmentName) attributes.add("ASSESSMENT_NAME");
        try {
            User user = authorizationService.getCurrentUser();
            String owner = user != null && user.getId() != null ? "user:" + user.getId() : "anonymous";
            ImportJobService.Job job = jobService.startWeb(
                    new ImportJobService.Starter(owner, user == null ? null : user.getId(), user == null ? null : user.getEmail()),
                    new SourceUpdateEngine.RunRequest(id, LocaleContextHolder.getLocale(), importService.controlsOf(catalog), importService.answersOf(catalog)),
                    subject, String.join(",", attributes));
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("ok", true);
            body.put("async", true);
            body.put("kind", job.kind);
            body.put("jobId", job.id);
            body.put("totalControls", job.totalControls);
            return ResponseEntity.accepted().body(body);
        } catch (RejectedExecutionException busy) {
            return error(429, "srv.assessment.import.busy", "Too many analyses are running. Please try again in a few minutes.");
        }
    }
}
