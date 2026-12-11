package com.govinc.process.action;

import com.govinc.assessment.Assessment;
import com.govinc.governance.GovernanceTask;
import com.govinc.process.entity.ProcessContext;
import com.govinc.service.GeneralConfigService;
import com.govinc.user.User;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import org.springframework.web.util.HtmlUtils;

import java.time.LocalDate;
import java.util.HashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Fills the {@code {placeholder}} templates of e-mails and tasks from the run's context. Only the fixed placeholder
 * list of the editor is replaced; anything else stays as written. For e-mail bodies the finished text is HTML-escaped
 * as a whole, so neither entity names nor the designer's text can inject markup.
 */
@Component
public class TemplateRenderer {

    private static final Pattern PLACEHOLDER = Pattern.compile("\\{([a-zA-Z][a-zA-Z0-9_.]*)}");

    @Autowired
    private GeneralConfigService generalConfigService;

    /** Plain text with the placeholders replaced. */
    public String text(String template, ProcessContext context, String processName) {
        return render(template, context, processName, false);
    }

    /**
     * Like {@link #text} but every substituted value is cut to one short line, for text that is sent to the AI as an
     * instruction: names and titles written by other users must not be able to add instructions of their own.
     */
    public String textWithShortValues(String template, ProcessContext context, String processName) {
        return render(template, context, processName, true);
    }

    private String render(String template, ProcessContext context, String processName, boolean shortValues) {
        if (template == null) {
            return "";
        }
        Map<String, String> values = values(context, processName);
        Matcher matcher = PLACEHOLDER.matcher(template);
        StringBuilder result = new StringBuilder();
        while (matcher.find()) {
            String value = values.get(matcher.group(1));
            if (value != null && shortValues) {
                value = value.replaceAll("\\p{Cntrl}+", " ").trim();
                value = value.length() > 120 ? value.substring(0, 120) : value;
            }
            matcher.appendReplacement(result, Matcher.quoteReplacement(value != null ? value : matcher.group(0)));
        }
        matcher.appendTail(result);
        return result.toString();
    }

    /** Text for an HTML e-mail body. */
    public String html(String template, ProcessContext context, String processName) {
        return HtmlUtils.htmlEscape(text(template, context, processName));
    }

    /** A single line: line breaks are removed so a template can never add mail headers. */
    public String singleLine(String template, ProcessContext context, String processName) {
        return text(template, context, processName).replaceAll("[\\r\\n]+", " ").trim();
    }

    private Map<String, String> values(ProcessContext context, String processName) {
        Map<String, String> values = new HashMap<>();
        Assessment assessment = context.assessment() != null ? context.assessment()
                : context.task() != null ? context.task().getAssessment() : null;
        GovernanceTask task = context.task();
        values.put("process.name", processName == null ? "" : processName);
        values.put("trigger.from", context.triggerFrom() == null ? "" : context.triggerFrom());
        values.put("trigger.to", context.triggerTo() == null ? "" : context.triggerTo());
        User actor = context.actor();
        values.put("actor.name", actor == null ? "" : ((actor.getFirstName() == null ? "" : actor.getFirstName()) + " "
                + (actor.getLastName() == null ? "" : actor.getLastName())).trim());
        if (assessment != null) {
            values.put("assessment.name", nullToEmpty(assessment.getName()));
            values.put("assessment.status", assessment.getStatus().name());
            values.put("assessment.catalog", assessment.getSecurityCatalog() == null ? "" : nullToEmpty(assessment.getSecurityCatalog().getName()));
            values.put("assessment.orgUnit", assessment.getOrgUnit() == null ? "" : nullToEmpty(assessment.getOrgUnit().getName()));
            values.put("assessment.link", baseUrl() + "/assessment/" + assessment.getId());
            values.put("assessment.id", String.valueOf(assessment.getId()));
            values.put("assessment.directLink", directLink(assessment));
        }
        values.put("trigger.note", context.triggerNote() == null ? "" : context.triggerNote());
        if (task != null) {
            values.put("task.title", nullToEmpty(task.getTitle()));
            values.put("task.status", task.getStatus().name());
            values.put("task.link", baseUrl() + "/governance/tasks");
        }
        return values;
    }

    /**
     * The absolute external (direct) link, only when the assessment has one that has not expired and the external access
     * URL is configured (a background process has no request to derive a host from); otherwise empty.
     */
    private String directLink(Assessment assessment) {
        if (assessment.getAssessmentUrls() == null || assessment.getAssessmentUrls().getUrl() == null) {
            return "";
        }
        LocalDate expiry = assessment.getUrlExpirationDate();
        if (expiry != null && !LocalDate.now().isBefore(expiry)) {
            return "";
        }
        return generalConfigService.buildConfiguredExternalAssessmentDirectUrl(assessment.getAssessmentUrls().getUrl());
    }

    /** The configured external base URL without the direct-link suffix, or empty for a relative link. */
    private String baseUrl() {
        String configured = generalConfigService.getExternalAccessUrl();
        return configured.endsWith("/assessment-direct") ? configured.substring(0, configured.length() - "/assessment-direct".length()) : configured;
    }

    private static String nullToEmpty(String value) {
        return value == null ? "" : value;
    }
}
