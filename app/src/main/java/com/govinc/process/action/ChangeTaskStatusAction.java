package com.govinc.process.action;

import com.govinc.governance.GovernanceTask;
import com.govinc.governance.GovernanceTaskRepository;
import com.govinc.governance.GovernanceTaskService;
import com.govinc.governance.TaskStatus;
import com.govinc.process.definition.graph.ActionType;
import com.govinc.process.engine.ActionHandler;
import com.govinc.process.engine.ActionInvocation;
import com.govinc.process.engine.ProcessActionException;
import com.govinc.process.entity.EntityRef;
import com.govinc.process.entity.EntityType;
import com.govinc.process.event.StatusChangeOrigin;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.stream.Collectors;

/**
 * {@code CHANGE_TASK_STATUS}: the tasks behind the {@code task} reference (the triggering task, tasks created earlier in
 * the run, or a fixed task) move to the target status through {@link GovernanceTaskService#changeStatus}, which
 * publishes the status event with origin {@code PROCESS} and this run's id.
 */
@Component
public class ChangeTaskStatusAction implements ActionHandler {

    @Autowired
    private GovernanceTaskService taskService;
    @Autowired
    private GovernanceTaskRepository taskRepository;
    @Autowired
    private ReferenceResolver references;

    @Override
    public ActionType type() {
        return ActionType.CHANGE_TASK_STATUS;
    }

    @Override
    public String execute(ActionInvocation invocation) {
        TaskStatus target = target(invocation);
        List<Long> ids = taskIds(invocation);
        if (ids.isEmpty()) {
            throw new ProcessActionException("There is no task to change in this run");
        }
        for (Long id : ids) {
            if (taskRepository.findById(id).isEmpty()) {
                throw new ProcessActionException("The task " + id + " no longer exists");
            }
        }
        for (Long id : ids) {
            taskService.changeStatus(id, target, invocation.run().owner(), StatusChangeOrigin.PROCESS, invocation.run().runId());
        }
        return "Set " + ids.size() + " task(s) to " + target + " (" + ids.stream().map(i -> "#" + i).collect(Collectors.joining(", ")) + ")";
    }

    @Override
    public String describe(ActionInvocation invocation) {
        List<Long> ids = taskIds(invocation);
        String titles = ids.stream().map(id -> taskRepository.findById(id).map(GovernanceTask::getTitle).orElse("#" + id))
                .collect(Collectors.joining(", "));
        return "set the task(s) " + (titles.isEmpty() ? "(none found)" : titles) + " to " + target(invocation);
    }

    private TaskStatus target(ActionInvocation invocation) {
        try {
            return TaskStatus.valueOf(String.valueOf(invocation.params().get("targetStatus")));
        } catch (IllegalArgumentException e) {
            throw new ProcessActionException("Invalid target status " + invocation.params().get("targetStatus"));
        }
    }

    private List<Long> taskIds(ActionInvocation invocation) {
        String reference = invocation.params().get("task") instanceof String s ? s : null;
        return references.refs(reference, invocation.context()).stream()
                .filter(ref -> ref.type() == EntityType.GOVERNANCE_TASK).map(EntityRef::id).distinct().toList();
    }
}
