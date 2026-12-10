package com.govinc.process.action;

import com.govinc.entity.EmailConfiguration;
import com.govinc.process.definition.graph.ActionType;
import com.govinc.process.definition.graph.ProcessGraphValidator;
import com.govinc.process.engine.ActionHandler;
import com.govinc.process.engine.ActionInvocation;
import com.govinc.process.engine.ProcessActionException;
import com.govinc.service.EmailService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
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
        String subject = subject(invocation);
        String body = renderer.html(text(invocation, "body"), invocation.context(), invocation.run().processName());
        if (aiGenerated(invocation)) {
            body = AI_NOTICE + "<br/><br/>" + body;
        }
        String sender = sender(invocation);
        List<String> failures = new ArrayList<>();
        int sent = 0;
        for (String recipient : recipients) {
            try {
                emailService.sendEmail(sender, List.of(recipient), subject, body);
                sent++;
            } catch (Exception e) {
                failures.add(recipient + ": " + (e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName()));
            }
        }
        if (!failures.isEmpty()) {
            throw new ProcessActionException("E-mail not delivered (" + sent + " of " + recipients.size() + " sent): "
                    + String.join("; ", failures));
        }
        return "Sent \"" + subject + "\" to " + sent + " recipient(s)";
    }

    @Override
    public String describe(ActionInvocation invocation) {
        List<String> recipients = recipients(invocation);
        String body = renderer.text(text(invocation, "body"), invocation.context(), invocation.run().processName());
        return "send the e-mail \"" + subject(invocation) + "\" to " + recipients.size() + " recipient(s)"
                + (recipients.isEmpty() ? "" : " (" + String.join(", ", recipients) + ")")
                + " with the text: \"" + (body.length() > 1000 ? body.substring(0, 1000) + "..." : body) + "\""
                + (aiGenerated(invocation) ? " [drafted by the AI]" : "");
    }

    private static boolean aiGenerated(ActionInvocation invocation) {
        return Boolean.TRUE.equals(invocation.params().get(AI_GENERATED));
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

    private String subject(ActionInvocation invocation) {
        String subject = renderer.singleLine(text(invocation, "subject"), invocation.context(), invocation.run().processName());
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
