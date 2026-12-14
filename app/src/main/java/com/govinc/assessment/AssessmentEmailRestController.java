package com.govinc.assessment;

import com.govinc.authorization.AuthorizationService;
import com.govinc.authorization.UnauthorizedException;
import com.govinc.i18n.MailDraftLanguage;
import com.govinc.service.EmailService;
import com.govinc.service.GeneralConfigService;
import com.govinc.user.User;
import com.govinc.user.UserRepository;
import com.govinc.util.OpenAIUtil;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.i18n.LocaleContextHolder;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * REST endpoints for sending e-mails related to an assessment.
 *
 * <ul>
 *   <li>POST /assessment/{id}/email/generate — generate AI-drafted email content</li>
 *   <li>POST /assessment/{id}/email/send    — send the email via configured SMTP</li>
 * </ul>
 */
@RestController
@RequestMapping("/assessment")
public class AssessmentEmailRestController {

    @Autowired
    private AssessmentRepository assessmentRepository;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private AuthorizationService authorizationService;

    @Autowired
    private OpenAIUtil openAIUtil;

    @Autowired
    private EmailService emailService;

    @Autowired
    private AssessmentUrlsService assessmentUrlsService;

    @Autowired
    private GeneralConfigService generalConfigService;

    @Autowired
    private com.govinc.user.ExternalIntervieweeService externalIntervieweeService;

    @Autowired
    private com.govinc.i18n.Messages msg;

    @GetMapping("/{id}/email/external-interviewees")
    public List<String> externalInterviewees(@PathVariable Long id) {
        if (!authorizationService.canCreateAssessment() || !authorizationService.canAccessAssessment(id)) {
            throw new UnauthorizedException(t("srv.assessment.email.permSend", "You do not have permission to send e-mails for this assessment."));
        }
        return externalIntervieweeService.getEmails(id);
    }

    /**
     * Generate an AI-drafted e-mail subject and body for an assessment.
     *
     * Request body:
     * {
     *   "purpose": "assessment" | "checking",
     *   "baseUrl": "https://app.example.com",       // optional, used to build the assessment link
     *   "recipientEmails": ["a@b.com", ...],        // optional, all currently entered recipients
     *   "recipientNames": ["Alice", ...],           // optional, parallel to recipientEmails (client-side hints)
     *   "linkType": "internal" | "external"
     * }
     *
     * Response:
     * { "subject": "...", "body": "..." }
     */
    @PostMapping("/{id}/email/generate")
    public ResponseEntity<?> generateEmailContent(
            @PathVariable Long id,
            @RequestBody Map<String, Object> payload) {

        if (!authorizationService.canCreateAssessment()) {
            throw new UnauthorizedException(t("srv.assessment.email.permSend", "You do not have permission to send e-mails for this assessment."));
        }

        Assessment assessment = assessmentRepository.findById(id)
                .orElseThrow(() -> new org.springframework.web.server.ResponseStatusException(
                        org.springframework.http.HttpStatus.NOT_FOUND, t("srv.assessment.notFound", "Assessment not found")));

        String purpose = payload.containsKey("purpose") ? String.valueOf(payload.get("purpose")) : "assessment";
        String baseUrl = payload.containsKey("baseUrl") ? String.valueOf(payload.get("baseUrl")) : "";
        if ("null".equals(baseUrl)) baseUrl = "";

        // Resolve sender name from logged-in user
        User currentUser = authorizationService.getCurrentUser();
        String senderName = currentUser != null ? currentUser.getName() : null;
        if (senderName == null || senderName.isBlank()) senderName = null;

        // Resolve recipient names: prefer a registered user's stored name, fall back to the client-supplied hint
        List<String> recipientNames = new java.util.ArrayList<>();
        Object rawEmailsObj = payload.get("recipientEmails");
        if (rawEmailsObj instanceof List<?> rawEmails && !rawEmails.isEmpty()) {
            Object rawNamesObj = payload.get("recipientNames");
            List<?> rawNames = rawNamesObj instanceof List<?> ln ? ln : List.of();
            for (int i = 0; i < rawEmails.size(); i++) {
                String email = String.valueOf(rawEmails.get(i)).trim().toLowerCase();
                if (email.isBlank() || "null".equals(email)) continue;
                String hint = i < rawNames.size() ? String.valueOf(rawNames.get(i)) : "";
                String name = userRepository.findByEmail(email).map(User::getName)
                        .filter(n -> n != null && !n.isBlank())
                        .orElse((hint != null && !hint.isBlank() && !"null".equals(hint)) ? hint : null);
                if (name != null) recipientNames.add(name);
            }
        }

        String linkType = payload.containsKey("linkType") ? String.valueOf(payload.get("linkType")) : "internal";
        if ("null".equals(linkType)) linkType = "internal";

        String assessmentLink;
        String urlPassword = null;
        if ("external".equalsIgnoreCase(linkType)) {
            // Ensure external URL exists; auto-create if missing
            if (assessment.getAssessmentUrls() == null || assessment.getAssessmentUrls().getUrl() == null) {
                AssessmentUrls created = assessmentUrlsService.createOrReplaceUrl(id);
                // Refresh assessment from DB so getAssessmentUrls() returns the new record
                assessment = assessmentRepository.findById(id).orElse(assessment);
            }
            String directUrl = assessment.getAssessmentUrls().getUrl();
            assessmentLink = directUrl.startsWith("http")
                    ? directUrl
                    : generalConfigService.buildAssessmentDirectUrl(directUrl, baseUrl);
            String pw = assessment.getAssessmentUrls().getPassword();
            if (pw != null && !pw.isBlank()) urlPassword = pw;
        } else {
            assessmentLink = baseUrl.isBlank()
                    ? "/assessment/" + id
                    : baseUrl.stripTrailing() + "/assessment/" + id;
        }

        String assessmentName = assessment.getName() != null ? assessment.getName()
                : t("mail.draft.assessment.defaultName", "Assessment #{0}", String.valueOf(id));
        String catalogName = assessment.getSecurityCatalog() != null ? assessment.getSecurityCatalog().getName() : "";

        // Pre-build the HTML hyperlink so the AI embeds it consistently
        String linkLabel = "checking".equalsIgnoreCase(purpose)
                ? t("mail.draft.assessment.linkLabel.checking", "View Assessment Results")
                : t("mail.draft.assessment.linkLabel.assessment", "Access the Assessment");
        String htmlLink = "<a href=\"" + assessmentLink + "\">" + linkLabel + "</a>";

        // Build greeting/salutation lines
        String recipientLine = recipientNames.isEmpty()
                ? ""
                : "Recipient name(s): " + String.join(", ", recipientNames) + "\n";
        String senderLine = senderName != null ? "Sender name: " + senderName + "\n" : "";
        String personalisationNote = "Use the recipient's given name in the salutation and sign off with the sender's name.\n" +
                                     "The body must be valid HTML (use <p>, <br>, etc.). Include the assessment link exactly as this HTML anchor: " + htmlLink + "\n" +
                                     (urlPassword != null
                                             ? "The external link is password-protected. Include this access password in the e-mail in clear text, e.g. \"Access password: " + urlPassword + "\".\n"
                                             : "");

        String prompt = buildPrompt(LocaleContextHolder.getLocale(), purpose, recipientLine, senderLine,
                assessmentName, catalogName, personalisationNote);

        String aiResponse = OpenAIUtil.requireUsable(openAIUtil.askAI(prompt, false));

        // Try to parse JSON from AI response
        try {
            // Strip potential markdown code fences
            String cleaned = aiResponse.trim();
            if (cleaned.startsWith("```")) {
                int start = cleaned.indexOf('\n') + 1;
                int end = cleaned.lastIndexOf("```");
                if (end > start) cleaned = cleaned.substring(start, end).trim();
            }
            org.json.JSONObject json = new org.json.JSONObject(cleaned);
            Map<String, String> result = new LinkedHashMap<>();
            result.put("subject", json.optString("subject", t("mail.draft.assessment.subject.default", "Assessment Notification")));
            result.put("body", json.optString("body", aiResponse));
            return ResponseEntity.ok(result);
        } catch (Exception e) {
            // AI didn't return valid JSON — return the raw text as body with a default subject
            Map<String, String> result = new LinkedHashMap<>();
            result.put("subject", "checking".equalsIgnoreCase(purpose)
                    ? t("mail.draft.assessment.subject.checking", "Please Review: {0}", assessmentName)
                    : t("mail.draft.assessment.subject.assessment", "Action Required: {0}", assessmentName));
            result.put("body", aiResponse);
            return ResponseEntity.ok(result);
        }
    }

    /**
     * Send an e-mail for the given assessment.
     *
     * Request body:
     * {
     *   "recipientEmails": ["a@b.com", ...],       // every recipient currently entered (assigned/corp-dir/manual)
     *   "corpDirRecipients": [{ "mail": ..., "displayName": ..., "givenName": ..., "surname": ... }, ...],
     *   "subject": "...",
     *   "body": "...",
     *   "linkType": "internal" | "external"
     * }
     */
    @PostMapping("/{id}/email/send")
    public ResponseEntity<?> sendEmail(
            @PathVariable Long id,
            @RequestBody Map<String, Object> payload) {

        if (!authorizationService.canCreateAssessment()) {
            throw new UnauthorizedException(t("srv.assessment.email.permSend", "You do not have permission to send e-mails for this assessment."));
        }

        Assessment assessment = assessmentRepository.findById(id)
                .orElseThrow(() -> new org.springframework.web.server.ResponseStatusException(
                        org.springframework.http.HttpStatus.NOT_FOUND, t("srv.assessment.notFound", "Assessment not found")));

        // Determine sender from currently logged-in user
        User currentUser = authorizationService.getCurrentUser();
        if (currentUser == null || currentUser.getEmail() == null || currentUser.getEmail().isBlank()) {
            return ResponseEntity.badRequest().body(
                    Map.of("error", t("srv.assessment.email.noSender", "Your account does not have a valid e-mail address configured as sender.")));
        }
        String from = currentUser.getEmail();

        Object rawEmailsObj = payload.get("recipientEmails");
        List<?> rawEmails = rawEmailsObj instanceof List<?> l ? l : List.of();
        @SuppressWarnings("unchecked")
        List<Map<String, String>> corpDirRecipients =
                (List<Map<String, String>>) payload.getOrDefault("corpDirRecipients", List.of());

        String linkType = payload.containsKey("linkType") ? String.valueOf(payload.get("linkType")) : "internal";
        if ("null".equals(linkType)) linkType = "internal";
        boolean internalLink = !"external".equalsIgnoreCase(linkType);

        // Normalize the freely-entered / picked recipient e-mail addresses
        List<String> recipientEmails = new java.util.ArrayList<>();
        for (Object o : rawEmails) {
            String email = String.valueOf(o).trim().toLowerCase();
            if (!email.isBlank() && email.contains("@") && !recipientEmails.contains(email)) {
                recipientEmails.add(email);
            }
        }

        boolean hasCorpDirRecipients = corpDirRecipients != null && !corpDirRecipients.isEmpty();

        if (recipientEmails.isEmpty() && !hasCorpDirRecipients) {
            return ResponseEntity.badRequest().body(Map.of("error", t("srv.assessment.email.noRecipients", "No recipients selected.")));
        }

        // Process corp-dir recipients: find or create user (preserving existing role),
        // add to assessment users, and collect their e-mails for sending.
        if (hasCorpDirRecipients) {
            for (Map<String, String> cdUser : corpDirRecipients) {
                String emailRaw = cdUser.getOrDefault("mail", "").trim();
                if (emailRaw.isBlank()) emailRaw = cdUser.getOrDefault("userPrincipalName", "").trim();
                if (emailRaw.isBlank() || !emailRaw.contains("@")) continue;
                final String cdEmail = emailRaw.toLowerCase();

                String gn = cdUser.getOrDefault("givenName", "").trim();
                String sn = cdUser.getOrDefault("surname",   "").trim();
                if (gn.isBlank() && sn.isBlank()) {
                    String display = cdUser.getOrDefault("displayName", "").trim();
                    int sp = display.lastIndexOf(' ');
                    if (sp > 0) { gn = display.substring(0, sp); sn = display.substring(sp + 1); }
                    else         { gn = display; }
                }
                final String givenName = gn;
                final String surname   = sn;

                // Find existing user or create new with ASSESSOR role; never overwrite an existing role
                User cdDbUser = userRepository.findByEmail(cdEmail).orElseGet(() -> {
                    User nu = new User(givenName, surname, cdEmail);
                    nu.setRole(com.govinc.user.Role.ASSESSOR);
                    return userRepository.save(nu);
                });

                // Add to assessment if not already present
                boolean alreadyMember = assessment.getUsers().stream()
                        .anyMatch(u -> u.getId().equals(cdDbUser.getId()));
                if (!alreadyMember) {
                    assessment.getUsers().add(cdDbUser);
                }

                if (cdDbUser.getEmail() != null && !cdDbUser.getEmail().isBlank()
                        && !recipientEmails.contains(cdDbUser.getEmail().toLowerCase())) {
                    recipientEmails.add(cdDbUser.getEmail().toLowerCase());
                }
            }
            assessmentRepository.save(assessment);
        }

        if (recipientEmails.isEmpty()) {
            return ResponseEntity.badRequest().body(
                    Map.of("error", t("srv.assessment.email.noValidRecipient", "None of the selected recipients have a valid e-mail address.")));
        }

        // Security check: the internal link requires a login, so it may only go to people who can log in —
        // i.e. already-registered users (this also covers corp-dir users just created/found above).
        if (internalLink) {
            List<String> unregistered = recipientEmails.stream()
                    .filter(email -> userRepository.findByEmail(email).isEmpty())
                    .collect(Collectors.toList());
            if (!unregistered.isEmpty()) {
                return ResponseEntity.badRequest().body(Map.of("error",
                        t("srv.assessment.email.internalLinkRestricted",
                                "The internal link can only be sent to registered users or corporate directory members. Not registered: {0}",
                                String.join(", ", unregistered))));
            }
        }

        String subject = String.valueOf(payload.getOrDefault("subject", ""));
        String body = String.valueOf(payload.getOrDefault("body", ""));

        if (subject.isBlank()) {
            return ResponseEntity.badRequest().body(Map.of("error", t("srv.assessment.email.subjectEmpty", "Subject must not be empty.")));
        }
        if (body.isBlank()) {
            return ResponseEntity.badRequest().body(Map.of("error", t("srv.assessment.email.bodyEmpty", "E-mail body must not be empty.")));
        }

        try {
            emailService.sendEmail(from, recipientEmails, subject, body);
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(Map.of("error", e.getMessage()));
        } catch (IllegalStateException e) {
            return ResponseEntity.badRequest().body(Map.of("error", e.getMessage()));
        } catch (Exception e) {
            return ResponseEntity.internalServerError().body(
                    Map.of("error", t("srv.assessment.email.sendFailed", "Failed to send e-mail: {0}", String.valueOf(e.getMessage()))));
        }
        if (!internalLink) {
            try {
                externalIntervieweeService.recordRecipients(id, recipientEmails);
            } catch (Exception e) {
                org.slf4j.LoggerFactory.getLogger(AssessmentEmailRestController.class)
                    .error("E-mail sent but external interviewees could not be recorded for assessment {}", id, e);
                return ResponseEntity.ok(Map.of("success", true, "warning", true, "message",
                        t("srv.assessment.email.sentExternalNotRecorded", "E-mail sent, but external interviewees could not be recorded. Please contact an administrator.")));
            }
        }
        return ResponseEntity.ok(Map.of(
                "success", true,
                "message", t("srv.assessment.email.sent", "E-mail sent to {0} recipient(s).", String.valueOf(recipientEmails.size()))));
    }

    /** Prompt for the AI draft; the model is told to write in the sender's language (the request locale). */
    static String buildPrompt(Locale locale, String purpose, String recipientLine, String senderLine,
                              String assessmentName, String catalogName, String personalisationNote) {
        String languageInstruction = MailDraftLanguage.promptInstruction(locale);
        if ("checking".equalsIgnoreCase(purpose)) {
            return "Write a professional and concise e-mail inviting the recipient to review and check the results of a " +
                     "completed security assessment.\n" +
                     recipientLine + senderLine +
                     "Assessment name: " + assessmentName + "\n" +
                     (catalogName.isBlank() ? "" : "Security catalog: " + catalogName + "\n") +
                     "\n" + personalisationNote +
                     "The e-mail should:\n" +
                     "- Thank the recipient for their involvement\n" +
                     "- Invite them to review the assessment results via the provided HTML link\n" +
                     "- Ask them to verify correctness and provide feedback if needed\n" +
                     "- Be polite and professional\n" +
                     languageInstruction + "\n" +
                     "Return ONLY a JSON object with two keys: \"subject\" and \"body\". No markdown, no code fences.";
        }
        return "Write a professional and motivating e-mail inviting the recipient to participate in a security assessment.\n" +
                 recipientLine + senderLine +
                 "Assessment name: " + assessmentName + "\n" +
                 (catalogName.isBlank() ? "" : "Security catalog: " + catalogName + "\n") +
                 "\n" + personalisationNote +
                 "The e-mail should:\n" +
                 "- Explain the purpose of the assessment briefly\n" +
                 "- Ask the recipient to complete their part of the assessment via the provided HTML link\n" +
                 "- Mention the importance of timely completion\n" +
                 "- Be polite and professional\n" +
                 languageInstruction + "\n" +
                 "Return ONLY a JSON object with two keys: \"subject\" and \"body\". No markdown, no code fences.";
    }

    private String t(String key, String fallback, Object... args) {
        if (msg != null) {
            return msg.getOrDefault(key, fallback, args);
        }
        return args.length == 0 ? fallback : java.text.MessageFormat.format(fallback, args);
    }
}
