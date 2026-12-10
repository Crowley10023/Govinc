package com.govinc.process.action;

import com.govinc.assessment.Assessment;
import com.govinc.assessment.AssessmentRepository;
import com.govinc.governance.GovernanceTask;
import com.govinc.governance.GovernanceTaskService;
import com.govinc.process.definition.graph.ActionType;
import com.govinc.process.engine.ActionHandler;
import com.govinc.process.engine.ActionInvocation;
import com.govinc.process.engine.ProcessActionException;
import com.govinc.process.entity.EntityType;
import com.govinc.process.entity.ProcessContext;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;

/**
 * {@code CREATE_TASK}: creates a governance task through {@link GovernanceTaskService} (so the existing new-task
 * notification mail still applies) and remembers it in the run as {@code run.createdTasks}. Unless the definition links
 * another assessment, the task is linked to the triggering assessment.
 */
@Component
public class CreateTaskAction implements ActionHandler {

    /** The run log output of this action starts like this; the engine reads the task ids back after a pause. */
    public static final String OUTPUT_PREFIX = "created task #";

    @Autowired
    private GovernanceTaskService taskService;
    @Autowired
    private AssessmentRepository assessmentRepository;
    @Autowired
    private ReferenceResolver references;
    @Autowired
    private TemplateRenderer renderer;

    @Override
    public ActionType type() {
        return ActionType.CREATE_TASK;
    }

    @Override
    public String execute(ActionInvocation invocation) {
        Map<String, Object> params = invocation.params();
        ProcessContext context = invocation.context();
        String title = title(invocation);
        String description = renderer.text(text(params, "description"), context, invocation.run().processName());
        if (Boolean.TRUE.equals(params.get(SendEmailAction.AI_GENERATED))) {
            description = (description.isBlank() ? "" : description + "\n\n") + "Drafted by the AI of a security process.";
        }
        Long assignee = references.users(text(params, "assignee"), context).stream().findFirst().map(u -> u.getId()).orElse(null);
        Long assessmentId = assessmentId(params, context);
        String dueDate = params.get("dueInDays") instanceof Number days ? LocalDate.now().plusDays(days.intValue()).toString() : null;

        GovernanceTask task = taskService.createTask(title, description, assignee,
                id(params, "control", EntityType.SECURITY_CONTROL, context), id(params, "catalog", EntityType.SECURITY_CATALOG, context),
                id(params, "domain", EntityType.SECURITY_CONTROL_DOMAIN, context), id(params, "project", EntityType.GOVERNANCE_PROJECT, context),
                dueDate, invocation.run().owner());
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
        String assignee = references.users(text(params, "assignee"), invocation.context()).stream().findFirst()
                .map(u -> ((u.getFirstName() == null ? "" : u.getFirstName()) + " " + (u.getLastName() == null ? "" : u.getLastName())).trim())
                .orElse("nobody");
        return "create the task \"" + title(invocation) + "\" assigned to " + assignee
                + (params.get("dueInDays") instanceof Number days ? ", due in " + days.intValue() + " day(s)" : "")
                + (text(params, "description").isBlank() ? "" : " with the description: \""
                + truncate(renderer.text(text(params, "description"), invocation.context(), invocation.run().processName()), 1000) + "\"")
                + (Boolean.TRUE.equals(params.get(SendEmailAction.AI_GENERATED)) ? " [drafted by the AI]" : "");
    }

    private static String truncate(String text, int max) {
        return text.length() > max ? text.substring(0, max) + "..." : text;
    }

    private String title(ActionInvocation invocation) {
        String title = renderer.singleLine(text(invocation.params(), "title"), invocation.context(), invocation.run().processName());
        return title.length() > 255 ? title.substring(0, 255) : title;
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
