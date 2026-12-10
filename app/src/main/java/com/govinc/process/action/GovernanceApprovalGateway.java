package com.govinc.process.action;

import com.govinc.governance.GovernanceTask;
import com.govinc.governance.GovernanceTaskService;
import com.govinc.process.definition.graph.GraphNode;
import com.govinc.process.engine.ApprovalGateway;
import com.govinc.process.engine.ProcessActionException;
import com.govinc.process.engine.ProcessRun;
import com.govinc.process.engine.ProcessRunRepository;
import com.govinc.process.engine.ProcessStepRun;
import com.govinc.process.engine.ProcessStepRunRepository;
import com.govinc.process.engine.RunInfo;
import com.govinc.process.engine.RunStatus;
import com.govinc.user.User;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * Asks for an approval with a governance task for the approver (the first of the resolved approvers; every resolved
 * approver may decide). The task lists what will happen; the run waits until someone decides in the run log.
 */
@Component
public class GovernanceApprovalGateway implements ApprovalGateway {

    @Autowired
    private GovernanceTaskService taskService;
    @Autowired
    private ProcessRunRepository runRepository;
    @Autowired
    private ProcessStepRunRepository stepRepository;
    @Autowired
    private ApprovalService approvalService;

    @Override
    public String request(RunInfo run, GraphNode node, String proposal) {
        ProcessRun processRun = runRepository.findById(run.runId())
                .orElseThrow(() -> new ProcessActionException("The run " + run.runId() + " no longer exists"));
        User approver = approvalService.approvers(processRun, node.id()).stream().findFirst()
                .orElseThrow(() -> new ProcessActionException("No approver could be resolved for the step " + node.id()));
        String title = "Approval required: " + run.processName();
        GovernanceTask task = taskService.createTask(title.length() > 255 ? title.substring(0, 255) : title,
                "The process \"" + run.processName() + "\" (run #" + run.runId() + ") asks for your approval to:\n" + proposal
                        + "\n\nApprove or reject it in the run log of the process.",
                approver.getId(), null, null, null, null, null, run.owner());
        stepRepository.findByRunIdOrderBySequenceAsc(run.runId()).stream()
                .filter(step -> step.getNodeId().equals(node.id()) && step.getStatus() == RunStatus.RUNNING)
                .reduce((first, second) -> second).ifPresent((ProcessStepRun step) -> {
                    step.setApprovalTaskId(task.getId());
                    stepRepository.save(step);
                });
        return "approval task #" + task.getId();
    }
}
