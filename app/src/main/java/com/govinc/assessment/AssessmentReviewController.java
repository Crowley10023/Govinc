package com.govinc.assessment;

import com.govinc.authorization.AuthorizationService;
import com.govinc.i18n.Messages;
import com.govinc.user.User;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.util.HtmlUtils;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * CR-008 point 6: "Return for rework" and the status history popup of the assessment details.
 * <ul>
 * <li>{@code POST /assessment/{id}/return-for-rework} {@code {note, extendLinkDays}}: the creator or an assigned ADMIN/ISM
 * (the rule of {@code /change-status}) sends an assessment in REVIEW back to OPEN with a required note; extending the
 * direct link additionally needs ADMIN/ISM (as creating it does).</li>
 * <li>{@code GET /assessment/{id}/status-history}: everybody who may open the assessment.</li>
 * </ul>
 */
@RestController
@RequestMapping("/assessment")
public class AssessmentReviewController {

    public record ReturnRequest(String note, Integer extendLinkDays) { }

    @Autowired
    private AssessmentRepository assessmentRepository;
    @Autowired
    private AssessmentReturnService returnService;
    @Autowired
    private AssessmentStatusHistoryRepository historyRepository;
    @Autowired
    private AuthorizationService authorizationService;
    @Autowired
    private Messages msg;
    @Autowired
    private AssessmentReviewInfo reviewInfo;
    @Autowired
    private AssessmentUrlsService urlsService;
    @Autowired
    private com.govinc.service.GeneralConfigService generalConfigService;

    @PostMapping("/{id}/return-for-rework")
    public ResponseEntity<Map<String, Object>> returnForRework(@PathVariable Long id, @RequestBody ReturnRequest request) {
        Assessment assessment = assessmentRepository.findById(id).orElse(null);
        if (assessment == null) {
            return error(HttpStatus.NOT_FOUND, "srv.assessment.return.notFound", "Assessment not found.");
        }
        User actor = currentUser();
        if (!canChangeStatus(assessment, actor)) {
            return error(HttpStatus.FORBIDDEN, "srv.assessment.permChangeStatus", "You do not have permission to change assessment status.");
        }
        Integer days = request.extendLinkDays();
        boolean extend = days != null && days > 0;
        if (extend && !(authorizationService.isAdmin() || authorizationService.isInformationSecurityManager())) {
            return error(HttpStatus.FORBIDDEN, "srv.assessment.return.permExtend", "You do not have permission to extend the direct link.");
        }
        try {
            AssessmentReturnService.Result result = returnService.returnForRework(id, request.note(), days, actor);
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("success", true);
            body.put("linkExtended", result.linkExtended());
            body.put("linkExpiry", result.linkExpiry() == null ? null : result.linkExpiry().toString());
            return ResponseEntity.ok(body);
        } catch (AssessmentReturnService.ReturnException e) {
            return switch (e.problem()) {
                case NOT_FOUND -> error(HttpStatus.NOT_FOUND, "srv.assessment.return.notFound", "Assessment not found.");
                case NOT_IN_REVIEW -> error(HttpStatus.CONFLICT, "srv.assessment.return.notInReview", "Only an assessment in review can be returned for rework.");
                case NOTE_REQUIRED -> error(HttpStatus.BAD_REQUEST, "srv.assessment.return.noteRequired", "Please enter a note for the interviewees.");
                case NOTE_TOO_LONG -> error(HttpStatus.BAD_REQUEST, "srv.assessment.return.noteTooLong", "The note is too long (at most {0} characters).",
                        String.valueOf(AssessmentStatusHistory.MAX_NOTE_LENGTH));
                case INVALID_DAYS -> error(HttpStatus.BAD_REQUEST, "srv.assessment.return.invalidDays", "The number of days must be between 1 and {0}.",
                        String.valueOf(AssessmentReturnService.MAX_EXTEND_DAYS));
            };
        }
    }

    /**
     * Subject and HTML body for the send-e-mail dialog, made of the note of the last return for rework (no AI). Same
     * permission as the other e-mail endpoints of the dialog; an external link that does not exist yet is created, as the
     * "generate" endpoint does.
     */
    @PostMapping("/{id}/email/return-template")
    public ResponseEntity<Map<String, Object>> returnTemplate(@PathVariable Long id, @RequestBody Map<String, Object> payload) {
        if (!authorizationService.canCreateAssessment() || !authorizationService.canAccessAssessment(id)) {
            return error(HttpStatus.FORBIDDEN, "srv.assessment.email.permSend", "You do not have permission to send e-mails for this assessment.");
        }
        Assessment assessment = assessmentRepository.findById(id).orElse(null);
        if (assessment == null) {
            return error(HttpStatus.NOT_FOUND, "srv.assessment.return.notFound", "Assessment not found.");
        }
        AssessmentStatusHistory returned = reviewInfo.activeReturn(assessment).orElse(null);
        if (returned == null) {
            return error(HttpStatus.CONFLICT, "srv.assessment.return.noNote", "This assessment has no returned note.");
        }
        String baseUrl = payload.get("baseUrl") instanceof String s && !"null".equals(s) ? s : "";
        boolean external = "external".equalsIgnoreCase(String.valueOf(payload.get("linkType")));
        String link;
        if (external) {
            if (assessment.getAssessmentUrls() == null || assessment.getAssessmentUrls().getUrl() == null) {
                urlsService.createOrReplaceUrl(id);
                assessment = assessmentRepository.findById(id).orElse(assessment);
            }
            String token = assessment.getAssessmentUrls().getUrl();
            link = token.startsWith("http") ? token : generalConfigService.buildAssessmentDirectUrl(token, baseUrl);
        } else {
            link = generalConfigService.buildInternalAssessmentUrl(id, baseUrl);
        }
        User sender = currentUser();
        String name = assessment.getName() != null ? assessment.getName() : msg.getOrDefault("mail.draft.assessment.defaultName", "Assessment #{0}", String.valueOf(id));
        String noteHtml = HtmlUtils.htmlEscape(returned.getNote()).replace("\r\n", "\n").replace("\n", "<br/>");
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("subject", msg.getOrDefault("mail.draft.return.subject", "Please revise: {0} (ID {1})", name, String.valueOf(id)));
        body.put("body", msg.getOrDefault("mail.draft.return.body",
                "<p>The assessment <b>{0}</b> (ID {1}) was returned for rework.</p><p><b>Note from the reviewer:</b><br/>{2}</p>"
                        + "<p><a href=\"{3}\">{4}</a></p><p>{5}</p>",
                HtmlUtils.htmlEscape(name), String.valueOf(id), noteHtml, HtmlUtils.htmlEscape(link),
                msg.getOrDefault("mail.draft.assessment.linkLabel.assessment", "Access the Assessment"),
                sender != null && sender.getName() != null ? HtmlUtils.htmlEscape(sender.getName()) : ""));
        return ResponseEntity.ok(body);
    }

    @GetMapping("/{id}/status-history")
    @Transactional(readOnly = true)
    public ResponseEntity<Map<String, Object>> statusHistory(@PathVariable Long id) {
        if (!authorizationService.canAccessAssessment(id)) {
            return error(HttpStatus.FORBIDDEN, "srv.assessment.permAccess", "You do not have permission to access this assessment.");
        }
        if (!assessmentRepository.existsById(id)) {
            return error(HttpStatus.NOT_FOUND, "srv.assessment.return.notFound", "Assessment not found.");
        }
        List<Map<String, Object>> rows = new ArrayList<>();
        for (AssessmentStatusHistory h : historyRepository.findByAssessmentIdOrderByChangedAtDescIdDesc(id)) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("from", h.getFromStatus().name());
            row.put("to", h.getToStatus().name());
            row.put("fromLabel", msg.getOrDefault("assessment.status." + h.getFromStatus().name(), h.getFromStatus().name()));
            row.put("toLabel", msg.getOrDefault("assessment.status." + h.getToStatus().name(), h.getToStatus().name()));
            row.put("actor", actorLabel(h));
            row.put("origin", h.getOrigin().name());
            row.put("note", h.getNote());
            row.put("at", h.getChangedAt().toString());
            rows.add(row);
        }
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("entries", rows);
        return ResponseEntity.ok(body);
    }

    private String actorLabel(AssessmentStatusHistory h) {
        if (h.getActorName() != null && !h.getActorName().isBlank()) {
            return h.getActorName();
        }
        return switch (h.getOrigin()) {
            case DIRECT -> msg.getOrDefault("assessmentDetails.history.actor.direct", "Interviewee (direct link)");
            case PROCESS -> msg.getOrDefault("assessmentDetails.history.actor.process", "Security process");
            default -> msg.getOrDefault("assessmentDetails.history.actor.unknown", "Unknown");
        };
    }

    /** The rule of {@code /change-status}: the creator, or an ADMIN/ISM who is assigned to the assessment. */
    private boolean canChangeStatus(Assessment assessment, User user) {
        if (user == null) {
            return false;
        }
        boolean creator = assessment.getCreatedBy() != null && user.getId().equals(assessment.getCreatedBy().getId());
        boolean adminOrIsm = authorizationService.isAdmin() || authorizationService.isInformationSecurityManager();
        boolean assigned = assessment.getUsers() != null && assessment.getUsers().stream().anyMatch(u -> user.getId().equals(u.getId()));
        return creator || (adminOrIsm && assigned);
    }

    private User currentUser() {
        try {
            return authorizationService.getCurrentUser();
        } catch (Exception e) {
            return null;
        }
    }

    private ResponseEntity<Map<String, Object>> error(HttpStatus status, String key, String fallback, Object... args) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("success", false);
        body.put("key", key);
        body.put("message", msg.getOrDefault(key, fallback, args));
        return ResponseEntity.status(status).body(body);
    }
}
