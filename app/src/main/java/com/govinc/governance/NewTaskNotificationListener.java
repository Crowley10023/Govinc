package com.govinc.governance;

import com.govinc.entity.EmailConfiguration;
import com.govinc.i18n.MailMessages;
import com.govinc.service.EmailService;
import java.util.List;
import java.util.Locale;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.web.util.HtmlUtils;

@Component
public class NewTaskNotificationListener {
    private static final Logger logger = LoggerFactory.getLogger(NewTaskNotificationListener.class);
    private final EmailService emailService;
    private final MailMessages mailMessages;

    public NewTaskNotificationListener(EmailService emailService, MailMessages mailMessages) {
        this.emailService = emailService;
        this.mailMessages = mailMessages;
    }

    @TransactionalEventListener(fallbackExecution = true)
    public void onNewTask(NewTaskNotification notification) {
        try {
            String sender = notification.sender();
            if (sender == null || sender.isBlank()) {
                EmailConfiguration config = emailService.getConfiguration();
                sender = config != null ? config.getSmtpUsername() : null;
            }
            if (sender == null || sender.isBlank()) {
                throw new IllegalStateException("No sender address is available for the task notification");
            }
            String title = notification.title() != null ? notification.title() : "";
            Locale locale = mailMessages.localeFor(notification.recipient());
            emailService.sendEmail(sender, List.of(notification.recipient()),
                    mailMessages.get(locale, "mail.newTask.subject", "New task assigned"),
                    mailMessages.get(locale, "mail.newTask.body", "A new task has been assigned to you: {0}",
                            HtmlUtils.htmlEscape(title)));
        } catch (Exception exception) {
            logger.warn("Could not send new task notification to {}", notification.recipient(), exception);
        }
    }
}