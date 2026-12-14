package com.govinc.process.action;

import com.govinc.entity.EmailConfiguration;
import com.govinc.i18n.MailMessages;
import com.govinc.process.definition.graph.ActionType;
import com.govinc.process.definition.graph.ProcessGraphValidator;
import com.govinc.process.engine.ActionHandler;
import com.govinc.process.engine.ActionInvocation;
import com.govinc.process.engine.ProcessActionException;
import com.govinc.service.EmailService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * {@code SEND_EMAIL}: one mail per recipient through the existing {@link EmailService}, which enforces the allowed
 * recipient domain. Recipients are people (users, roles) or external interviewees of the assessment, never free
 * addresses; the number is capped.
 */
@Component
public class SendEmailAction implements ActionHandler {

    /** Marks parameters written by the AI (set by the decision parser); such a mail starts with a visible notice. */
    public static final String AI_GENERATED = "aiGenerated";
    static final String AI_NOTICE = "This message was drafted by the AI of a security process.";

    @Autowired
    private EmailService emailService;
    @Autowired
    private ReferenceResolver references;
    @Autowired
    private TemplateRenderer renderer;
    @Autowired
    private MailMessages mailMessages;

    @Override
    public ActionType type() {
        return ActionType.SEND_EMAIL;
    }

    @Override
    public String execute(ActionInvocation invocation) {
        List<String> recipients = recipients(invocation);
        if (recipients.isEmpty()) {
            return "No recipient could be resolved; no e-mail sent";
        }
        String sender = sender(invocation);
        Map<Locale, String[]> rendered = new HashMap<>();
        List<String> failures = new ArrayList<>();
        int sent = 0;
        for (String recipient : recipients) {
            Locale locale = localised(invocation) ? mailMessages.localeFor(recipient) : null;
            String[] mail = rendered.computeIfAbsent(locale, l -> new String[] { subject(invocation, l), body(invocation, l) });
            try {
                emailService.sendEmail(sender, List.of(recipient), mail[0], mail[1]);
                sent++;
            } catch (Exception e) {
                failures.add(recipient + ": " + (e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName()));
            }
        }
        String subject = rendered.values().iterator().next()[0];
        if (!failures.isEmpty()) {
            throw new ProcessActionException("E-mail not delivered (" + sent + " of " + recipients.size() + " sent): "
                    + String.join("; ", failures));
        }
        return "Sent \"" + subject + "\" to " + sent + " recipient(s)";
    }

    @Override
    public String describe(ActionInvocation invocation) {
        List<String> recipients = recipients(invocation);
        Locale locale = localised(invocation) ? mailMessages.localeFor(null) : null;
        String body = renderer.text(localisedText(invocation, "bodyKey", "body", locale), invocation.context(), invocation.run().processName());
        return "send the e-mail \"" + subject(invocation, locale) + "\" to " + recipients.size() + " recipient(s)"
                + (recipients.isEmpty() ? "" : " (" + String.join(", ", recipients) + ")")
                + " with the text: \"" + (body.length() > 1000 ? body.substring(0, 1000) + "..." : body) + "\""
                + (aiGenerated(invocation) ? " [drafted by the AI]" : "");
    }

    private static boolean aiGenerated(ActionInvocation invocation) {
        return Boolean.TRUE.equals(invocation.params().get(AI_GENERATED));
    }

    /** Whether the definition has bundle keys for the texts (then every recipient gets the text in his language). */
    private static boolean localised(ActionInvocation invocation) {
        return !aiGenerated(invocation) && (text(invocation, "subjectKey").startsWith(CreateTaskAction.TEXT_KEY_PREFIX)
                || text(invocation, "bodyKey").startsWith(CreateTaskAction.TEXT_KEY_PREFIX));
    }

    /** The bundle text for the key parameter in the given language when the definition has one, else the plain text. */
    private String localisedText(ActionInvocation invocation, String keyParam, String textParam, Locale locale) {
        String key = text(invocation, keyParam);
        if (!key.startsWith(CreateTaskAction.TEXT_KEY_PREFIX) || aiGenerated(invocation)) {
            return text(invocation, textParam);
        }
        return mailMessages.get(locale, key, text(invocation, textParam));
    }

    private String body(ActionInvocation invocation, Locale locale) {
        String body = renderer.html(localisedText(invocation, "bodyKey", "body", locale), invocation.context(), invocation.run().processName());
        return aiGenerated(invocation) ? AI_NOTICE + "<br/><br/>" + body : body;
    }

    private List<String> recipients(ActionInvocation invocation) {
        Object configured = invocation.params().get("recipients");
        Map<String, String> unique = new LinkedHashMap<>();
        if (configured instanceof List<?> list) {
            for (Object value : list) {
                references.emails(value instanceof String s ? s : null, invocation.context())
                        .forEach(email -> unique.putIfAbsent(email.toLowerCase(), email));
            }
        }
        if (unique.size() > ProcessGraphValidator.MAX_RECIPIENTS) {
            throw new ProcessActionException("The e-mail would go to " + unique.size() + " recipients; at most "
                    + ProcessGraphValidator.MAX_RECIPIENTS + " are allowed");
        }
        return new ArrayList<>(unique.values());
    }

    private String subject(ActionInvocation invocation, Locale locale) {
        String subject = renderer.singleLine(localisedText(invocation, "subjectKey", "subject", locale), invocation.context(), invocation.run().processName());
        return subject.length() > 200 ? subject.substring(0, 200) : subject;
    }

    private static String text(ActionInvocation invocation, String key) {
        return invocation.params().get(key) instanceof String s ? s : "";
    }

    /** The process owner's address, else the configured SMTP account. */
    private String sender(ActionInvocation invocation) {
        String owner = invocation.run().owner() == null ? null : invocation.run().owner().getEmail();
        if (owner != null && !owner.isBlank()) {
            return owner;
        }
        EmailConfiguration config = emailService.getConfiguration();
        String account = config == null ? null : config.getSmtpUsername();
        if (account == null || account.isBlank()) {
            throw new ProcessActionException("No sender address is available for the e-mail");
        }
        return account;
    }
}
