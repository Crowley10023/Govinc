package com.govinc.macro.step;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.govinc.assessment.Assessment;
import com.govinc.assessment.AssessmentDirectUrlService;
import com.govinc.assessment.AssessmentRepository;
import com.govinc.authorization.AuthorizationService;
import com.govinc.macro.model.MacroStepType;
import com.govinc.macro.service.MacroEmailService;
import com.govinc.macro.service.MacroLookupService;
import com.govinc.service.EmailService;
import com.govinc.service.GeneralConfigService;
import com.govinc.user.ExternalIntervieweeService;
import com.govinc.user.User;
import com.govinc.user.UserRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.servlet.support.ServletUriComponentsBuilder;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * {@code SEND_EMAIL} (CR-007 section 1a): the invitation e-mail for the assessment of the latest
 * {@code CREATE_ASSESSMENT} step. Recipients are automatic (the interviewees of that step, mode FIXED) or asked (ASK);
 * the content is written by the AI (preview in the wizard) or by a person. Everything that can be checked is checked
 * when the answers are resolved; the mails are sent after the macro transaction has committed (D10), one personalised
 * mail per recipient, and a delivery error is reported in the result instead of undoing the macro.
 */
@Component
public class SendEmailStepHandler extends AbstractMacroStepHandler {

    private static final Logger log = LoggerFactory.getLogger(SendEmailStepHandler.class);

    static final String RECIPIENTS = "recipients";
    static final String LINK_TYPE = "linkType";
    static final String CONTENT = "content";
    static final String LINK_INTERNAL = "internal";
    static final String LINK_EXTERNAL = "external";
    private static final String TARGETS = "_targets";

    private static final List<MacroFieldDef> FIELDS = List.of(
            MacroFieldDef.recipients(RECIPIENTS),
            MacroFieldDef.choice(LINK_TYPE, LINK_INTERNAL, LINK_EXTERNAL),
            MacroFieldDef.emailContent(CONTENT));

    /** One addressee: the address, the name for {@code {recipientName}} (may be null) and whether the person can log in. */
    record Target(String email, String name, boolean registered) { }

    @Autowired
    private AuthorizationService authorization;
    @Autowired
    private AssessmentRepository assessments;
    @Autowired
    private AssessmentDirectUrlService directUrlService;
    @Autowired
    private GeneralConfigService generalConfig;
    @Autowired
    private EmailService emailService;
    @Autowired
    private MacroEmailService emailTexts;
    @Autowired
    private ExternalIntervieweeService externalInterviewees;
    @Autowired
    private UserRepository users;
    @Autowired
    private PlatformTransactionManager transactionManager;

    @Override
    public MacroStepType type() {
        return MacroStepType.SEND_EMAIL;
    }

    @Override
    public List<MacroFieldDef> fields() {
        return FIELDS;
    }

    /** The right of the "Send e-mail" dialog of the assessment details. */
    @Override
    public boolean isPermitted() {
        return authorization.canCreateAssessment();
    }

    @Override
    public List<MacroStepType> requires() {
        return List.of(MacroStepType.CREATE_ASSESSMENT);
    }

    // ---------------------------------------------------------------- presets

    @Override
    protected void checkPresetRules(StepPresets presets, List<MacroStepType> earlier, MacroIssues issues) {
        FieldPreset content = presets.get(CONTENT);
        if (content != null && content.mode() == MacroFieldMode.FIXED && content.hasValue()) {
            EmailContent parsed = parseQuietly(content.value());
            if (parsed != null && parsed.source() == EmailContent.Source.USER && !parsed.hasText()) {
                issues.add("macro.validation.contentTextRequired", CONTENT, fieldLabel(CONTENT));
            }
        }
    }

    @Override
    public void checkAssessmentStep(StepPresets presets, StepPresets assessmentPresets, MacroIssues issues) {
        FieldPreset recipients = presets.get(RECIPIENTS);
        if (recipients == null || recipients.mode() != MacroFieldMode.FIXED) {
            return;
        }
        FieldPreset source = assessmentPresets == null ? null : assessmentPresets.get(CreateAssessmentStepHandler.INTERVIEWEES);
        boolean asked = source != null && source.mode() == MacroFieldMode.ASK;
        boolean valued = source != null && source.mode() != MacroFieldMode.ASK && source.hasValue();
        if (!asked && !valued) {
            issues.add("macro.validation.recipientsNeedInterviewees", RECIPIENTS, fieldLabel(RECIPIENTS));
            return;
        }
        FieldPreset link = presets.get(LINK_TYPE);
        boolean internal = link != null && link.mode() == MacroFieldMode.FIXED && link.hasValue()
                && LINK_INTERNAL.equals(link.value().asText());
        if (internal && valued && hasPeople(source)) {
            issues.add("macro.validation.internalLinkNeedsUsers", LINK_TYPE, fieldLabel(LINK_TYPE));
        }
    }

    private static boolean hasPeople(FieldPreset source) {
        try {
            return !MacroRecipients.parse(source.value()).people().isEmpty();
        } catch (MacroPresetException e) {
            return false;
        }
    }

    /** Automatic recipients come from the interviewees of the create step, which must then not stay empty. */
    @Override
    public boolean needsAssessmentInterviewees(StepPresets presets) {
        FieldPreset recipients = presets.get(RECIPIENTS);
        return recipients != null && recipients.mode() == MacroFieldMode.FIXED;
    }

    private static EmailContent parseQuietly(JsonNode value) {
        try {
            return EmailContent.parse(value);
        } catch (MacroPresetException e) {
            return null;
        }
    }

    // ---------------------------------------------------------------- answers

    /** The preview of an AI text is always shown to the user, also when the source is fixed. */
    @Override
    public boolean askedWhenFixed(MacroFieldDef field, FieldPreset preset) {
        if (!CONTENT.equals(field.name()) || preset == null || !preset.hasValue()) {
            return false;
        }
        EmailContent content = parseQuietly(preset.value());
        return content != null && content.source() == EmailContent.Source.AI;
    }

    @Override
    protected JsonNode rawOverride(MacroFieldDef def, FieldPreset preset, MacroFieldMode mode, Map<String, JsonNode> answers,
                                   RunContext context) {
        if (RECIPIENTS.equals(def.name()) && mode == MacroFieldMode.FIXED && !context.assessmentInterviewees().isEmpty()) {
            return context.assessmentInterviewees().toJson();
        }
        if (CONTENT.equals(def.name()) && mode == MacroFieldMode.FIXED && askedWhenFixed(def, preset)) {
            // the fixed source stays; the draft the user saw (and maybe edited) travels as the answer
            ObjectNode merged = parseQuietly(preset.value()).toJson();
            JsonNode answer = answers.get(CONTENT);
            if (answer != null && answer.isObject()) {
                for (String key : List.of("subject", "body")) {
                    JsonNode value = answer.get(key);
                    if (value != null && !value.isNull()) {
                        merged.set(key, value);
                    }
                }
            }
            return merged;
        }
        return null;
    }

    @Override
    protected void finish(Map<String, Object> values, RunContext context, MacroIssues issues) {
        MacroRecipients.Recipients recipients = (MacroRecipients.Recipients) values.get(RECIPIENTS);
        String link = (String) values.get(LINK_TYPE);
        EmailContent content = (EmailContent) values.get(CONTENT);

        if (!context.assessmentInterviewees().directoryUsers().containsAll(recipients.directoryUsers())) {
            issues.add("macro.validation.recipientsShape", RECIPIENTS);
        }
        List<Target> targets = targets(recipients, issues);
        if (targets.isEmpty() && issues.isEmpty()) {
            issues.add("macro.validation.recipientsRequired", RECIPIENTS, fieldLabel(RECIPIENTS));
        }
        if (LINK_INTERNAL.equals(link)) {
            List<String> unregistered = targets.stream().filter(t -> !t.registered()).map(Target::email).toList();
            if (!unregistered.isEmpty()) {
                issues.add("macro.validation.internalLinkRestricted", LINK_TYPE, String.join(", ", unregistered));
            }
        }
        if (content.source() == EmailContent.Source.USER && !content.hasText()) {
            issues.add("macro.validation.contentTextRequired", CONTENT, fieldLabel(CONTENT));
        }
        User actor = context.actor();
        if (actor == null || actor.getEmail() == null || actor.getEmail().isBlank()) {
            issues.add("macro.validation.senderMissing", RECIPIENTS);
        }
        if (issues.isEmpty()) {
            try {
                emailService.checkDeliverable(targets.stream().map(Target::email).toList());
            } catch (IllegalStateException | IllegalArgumentException e) {
                issues.add("macro.validation.emailNotDeliverable", RECIPIENTS, e.getMessage());
            }
        }
        values.put(TARGETS, targets);
    }

    private List<Target> targets(MacroRecipients.Recipients recipients, MacroIssues issues) {
        Map<String, Target> unique = new LinkedHashMap<>();
        for (Long id : recipients.userIds()) {
            User user = users.findById(id).orElse(null);
            if (user == null) {
                continue;
            }
            if (user.getEmail() == null || user.getEmail().isBlank()) {
                issues.add("macro.validation.recipientNoEmail", RECIPIENTS, MacroLookupService.displayName(user));
                continue;
            }
            String name = MacroLookupService.displayName(user);
            unique.putIfAbsent(user.getEmail().trim().toLowerCase(Locale.ROOT),
                    new Target(user.getEmail().trim(), name.isBlank() ? null : name, true));
        }
        for (MacroRecipients.DirectoryUser user : recipients.directoryUsers()) {
            String name = user.displayName();
            unique.putIfAbsent(user.email().toLowerCase(Locale.ROOT),
                    new Target(user.email(), name == null || name.isBlank() ? null : name, true));
        }
        for (MacroRecipients.Person person : recipients.people()) {
            unique.putIfAbsent(person.email().toLowerCase(Locale.ROOT),
                    new Target(person.email(), person.name(), users.existsByEmailIgnoreCase(person.email())));
        }
        return new ArrayList<>(unique.values());
    }

    // ---------------------------------------------------------------- execution

    @Override
    @SuppressWarnings("unchecked")
    public StepResult execute(ResolvedStep step, RunContext context) {
        requirePermitted();
        Long assessmentId = context.lastAssessmentId();
        if (assessmentId == null) {
            throw new IllegalStateException("No assessment was created by an earlier step");
        }
        Map<String, Object> values = step.values();
        List<Target> targets = (List<Target>) values.get(TARGETS);
        EmailContent content = (EmailContent) values.get(CONTENT);
        boolean external = LINK_EXTERNAL.equals(values.get(LINK_TYPE));

        Assessment assessment = assessments.findById(assessmentId)
                .orElseThrow(() -> new IllegalStateException("The assessment does not exist"));
        String assessmentName = assessment.getName() == null ? "#" + assessmentId : assessment.getName();
        String catalogName = assessment.getSecurityCatalog() == null ? "" : assessment.getSecurityCatalog().getName();
        String linkUrl;
        String password = null;
        if (external) {
            if (assessment.getAssessmentUrls() == null || assessment.getAssessmentUrls().getUrl() == null) {
                directUrlService.create(assessmentId, null);
                assessment = assessments.findById(assessmentId).orElseThrow();
            }
            linkUrl = generalConfig.buildAssessmentDirectUrl(assessment.getAssessmentUrls().getUrl(), baseUrl());
            password = assessment.getAssessmentUrls().getPassword();
        } else {
            linkUrl = generalConfig.buildInternalAssessmentUrl(assessmentId, baseUrl());
        }

        String subject = content.subject();
        String body = content.body();
        if (content.source() == EmailContent.Source.AI && (subject == null || body == null)) {
            MacroEmailService.Draft draft = emailTexts.draft(content.purpose(), assessmentName, catalogName);
            subject = subject == null ? draft.subject() : subject;
            body = body == null ? draft.body() : body;
        }

        String from = context.actor().getEmail();
        String senderName = MacroLookupService.displayName(context.actor());
        boolean checking = EmailContent.PURPOSE_CHECKING.equals(content.purpose());
        String linkLabel = msg.get(checking ? "mail.draft.assessment.linkLabel.checking" : "mail.draft.assessment.linkLabel.assessment");
        String nameFallback = msg.get("macro.email.nameFallback");
        String passwordText = password == null || password.isBlank() ? null : msg.get("macro.email.password", password);

        record Mail(String email, String subject, String body) { }
        List<Mail> mails = new ArrayList<>();
        for (Target target : targets) {
            Map<String, String> placeholders = MacroEmailService.values(
                    target.name() == null ? nameFallback : target.name(), assessmentName, linkUrl, senderName);
            String html = MacroEmailService.renderBody(body, placeholders, linkUrl, linkLabel);
            if (passwordText != null) {
                html += "\n\n" + MacroEmailService.escape(passwordText);
            }
            mails.add(new Mail(target.email(), MacroEmailService.renderSubject(subject, placeholders), html));
        }

        Map<String, Object> data = new LinkedHashMap<>();
        data.put("assessmentId", assessmentId);
        data.put("linkType", external ? LINK_EXTERNAL : LINK_INTERNAL);
        data.put("recipientCount", mails.size());
        data.put("sent", 0);
        List<String> failed = new ArrayList<>();
        data.put("failed", failed);
        context.afterCommit(() -> {
            List<String> delivered = new ArrayList<>();
            for (Mail mail : mails) {
                try {
                    emailService.sendEmail(from, List.of(mail.email()), mail.subject(), mail.body());
                    delivered.add(mail.email());
                } catch (Exception e) {
                    log.warn("Macro e-mail for assessment {} was not delivered to one recipient: {}", assessmentId, e.getClass().getSimpleName());
                    failed.add(mail.email() + ": " + (e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage()));
                }
            }
            data.put("sent", delivered.size());
            if (external && !delivered.isEmpty()) {
                recordInterviewees(assessmentId, delivered);
            }
        });
        return new StepResult(step.position(), type(), data);
    }

    /** Same bookkeeping as the e-mail dialog; the macro transaction is over, so this has its own. */
    private void recordInterviewees(Long assessmentId, List<String> delivered) {
        try {
            TransactionTemplate template = new TransactionTemplate(transactionManager);
            template.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
            template.executeWithoutResult(status -> externalInterviewees.recordRecipients(assessmentId, delivered));
        } catch (Exception e) {
            log.error("Macro e-mail sent but external interviewees could not be recorded for assessment {}", assessmentId, e);
        }
    }

    private static String baseUrl() {
        try {
            return ServletUriComponentsBuilder.fromCurrentContextPath().build().toUriString();
        } catch (IllegalStateException e) {
            return "";
        }
    }
}
