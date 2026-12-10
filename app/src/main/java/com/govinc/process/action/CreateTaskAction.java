package com.govinc.process.action;

import com.govinc.assessment.Assessment;
import com.govinc.assessment.AssessmentRepository;
import com.govinc.governance.GovernanceTask;
import com.govinc.governance.GovernanceTaskService;
import com.govinc.i18n.MailMessages;
import com.govinc.process.definition.graph.ActionType;
import com.govinc.process.engine.ActionHandler;
import com.govinc.process.engine.ActionInvocation;
import com.govinc.process.engine.ProcessActionException;
import com.govinc.process.engine.ProcessActionSkippedException;
import com.govinc.process.entity.EntityType;
import com.govinc.process.entity.ProcessContext;
import com.govinc.user.User;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * {@code CREATE_TASK}: creates a governance task through {@link GovernanceTaskService} (so the existing new-task
 * notification mail still applies) and remembers it in the run as {@code run.createdTasks}. Unless the definition links
 * another assessment, the task is linked to the triggering assessment.
 * <p>
 * Optional parameters beyond the text fields: {@code createdBy} (a user reference; the task is created by that user
 * instead of the process owner, and the step is SKIPPED when it resolves to nobody) and {@code titleKey} /
 * {@code descriptionKey} (message keys {@code process.text.*}: the text is taken from the bundle in the language of the
 * assignee; the plain {@code title} / {@code description} is the fallback and what the editor shows).
 */
@Component
public class CreateTaskAction implements ActionHandler {

    /** The run log output of this action starts like this; the engine reads the task ids back after a pause. */
    public static final String OUTPUT_PREFIX = "created task #";

    /** Message keys of localised task texts must start with this prefix. */
    public static final String TEXT_KEY_PREFIX = "process.text.";

    @Autowired
    private GovernanceTaskService taskService;
    @Autowired
    private AssessmentRepository assessmentRepository;
    @Autowired
    private ReferenceResolver references;
    @Autowired
    private TemplateRenderer renderer;
    @Autowired
    private MailMessages mailMessages;

    @Override
    public ActionType type() {
        return ActionType.CREATE_TASK;
    }

    @Override
    public String execute(ActionInvocation invocation) {
        Map<String, Object> params = invocation.params();
        ProcessContext context = invocation.context();
        User creator = null;
        if (!text(params, "createdBy").isBlank()) {
            creator = references.users(text(params, "createdBy"), context).stream().findFirst()
                    .orElseThrow(() -> new ProcessActionSkippedException("No creator to create the task for"));
        }
        User assignee = references.users(text(params, "assignee"), context).stream().findFirst().orElse(null);
        Locale locale = mailMessages.localeFor(assignee != null ? assignee.getEmail() : null);
        String title = title(invocation, locale);
        String description = renderer.text(localised(params, "descriptionKey", "description", locale), context, invocation.run().processName());
        if (Boolean.TRUE.equals(params.get(SendEmailAction.AI_GENERATED))) {
            description = (description.isBlank() ? "" : description + "\n\n") + "Drafted by the AI of a security process.";
        }
        Long assessmentId = assessmentId(params, context);
        String dueDate = params.get("dueInDays") instanceof Number days ? LocalDate.now().plusDays(days.intValue()).toString() : null;

        GovernanceTask task = taskService.createTask(title, description, assignee != null ? assignee.getId() : null,
                id(params, "control", EntityType.SECURITY_CONTROL, context), id(params, "catalog", EntityType.SECURITY_CATALOG, context),
                id(params, "domain", EntityType.SECURITY_CONTROL_DOMAIN, context), id(params, "project", EntityType.GOVERNANCE_PROJECT, context),
                dueDate, creator != null ? creator : invocation.run().owner());
        if (assessmentId != null) {
            Assessment assessment = assessmentRepository.findById(assessmentId)
                    .orElseThrow(() -> new ProcessActionException("The assessment " + assessmentId + " no longer exists"));
            task.setAssessment(assessment);
            task = taskService.save(task);
        }
        context.createdTasks().add(task);
        return OUTPUT_PREFIX + task.getId() + ": " + title;
    }

    @Override
    public String describe(ActionInvocation invocation) {
        Map<String, Object> params = invocation.params();
        if (!text(params, "createdBy").isBlank() && references.users(text(params, "createdBy"), invocation.context()).isEmpty()) {
            return "skip the task creation because there is no creator";
        }
        User assigned = references.users(text(params, "assignee"), invocation.context()).stream().findFirst().orElse(null);
        String assignee = assigned == null ? "nobody"
                : ((assigned.getFirstName() == null ? "" : assigned.getFirstName()) + " " + (assigned.getLastName() == null ? "" : assigned.getLastName())).trim();
        Locale locale = mailMessages.localeFor(assigned != null ? assigned.getEmail() : null);
        return "create the task \"" + title(invocation, locale) + "\" assigned to " + assignee
                + (params.get("dueInDays") instanceof Number days ? ", due in " + days.intValue() + " day(s)" : "")
                + (text(params, "description").isBlank() && text(params, "descriptionKey").isBlank() ? "" : " with the description: \""
                + truncate(renderer.text(localised(params, "descriptionKey", "description", locale), invocation.context(), invocation.run().processName()), 1000) + "\"")
                + (Boolean.TRUE.equals(params.get(SendEmailAction.AI_GENERATED)) ? " [drafted by the AI]" : "");
    }

    private static String truncate(String text, int max) {
        return text.length() > max ? text.substring(0, max) + "..." : text;
    }

    private String title(ActionInvocation invocation, Locale locale) {
        String title = renderer.singleLine(localised(invocation.params(), "titleKey", "title", locale), invocation.context(), invocation.run().processName());
        return title.length() > 255 ? title.substring(0, 255) : title;
    }

    /**
     * The template text: the bundle text for {@code keyParam} in the given language when the definition has one, else the
     * plain text. Text written by an AI never uses a key (the AI replaces the plain text).
     */
    private String localised(Map<String, Object> params, String keyParam, String textParam, Locale locale) {
        String key = text(params, keyParam);
        if (!key.startsWith(TEXT_KEY_PREFIX) || Boolean.TRUE.equals(params.get(SendEmailAction.AI_GENERATED))) {
            return text(params, textParam);
        }
        return mailMessages.get(locale, key, text(params, textParam));
    }

    /** The linked assessment: the configured one, else the triggering assessment (or the one of the triggering task). */
    private Long assessmentId(Map<String, Object> params, ProcessContext context) {
        String configured = text(params, "assessment");
        if (!configured.isBlank()) {
            return references.firstId(configured, EntityType.ASSESSMENT, context).orElse(null);
        }
        if (context.assessment() != null) {
            return context.assessment().getId();
        }
        return context.task() != null && context.task().getAssessment() != null ? context.task().getAssessment().getId() : null;
    }

    private Long id(Map<String, Object> params, String key, EntityType type, ProcessContext context) {
        return references.firstId(text(params, key), type, context).orElse(null);
    }

    private static String text(Map<String, Object> params, String key) {
        return params.get(key) instanceof String s ? s : "";
    }

    /** Ids of the tasks a list of earlier step outputs reports as created. */
    public static List<Long> createdTaskIds(List<String> outputs) {
        java.util.regex.Pattern pattern = java.util.regex.Pattern.compile("^" + java.util.regex.Pattern.quote(OUTPUT_PREFIX) + "(\\d+):");
        return outputs.stream().filter(o -> o != null).map(pattern::matcher).filter(java.util.regex.Matcher::find)
                .map(m -> Long.valueOf(m.group(1))).toList();
    }
}
