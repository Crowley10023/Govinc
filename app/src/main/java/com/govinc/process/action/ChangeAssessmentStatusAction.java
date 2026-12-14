package com.govinc.process.action;

import com.govinc.assessment.Assessment;
import com.govinc.assessment.AssessmentRepository;
import com.govinc.assessment.AssessmentStatus;
import com.govinc.assessment.AssessmentStatusTransitionService;
import com.govinc.process.definition.graph.ActionType;
import com.govinc.process.definition.graph.ExecutionMode;
import com.govinc.process.engine.ActionHandler;
import com.govinc.process.engine.ActionInvocation;
import com.govinc.process.engine.ProcessActionException;
import com.govinc.process.engine.ProcessPermissionService;
import com.govinc.process.entity.EntityType;
import com.govinc.process.entity.ProcessContext;
import com.govinc.process.event.StatusChangeOrigin;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * {@code CHANGE_ASSESSMENT_STATUS}: only through {@link AssessmentStatusTransitionService}, so the same rules and side
 * effects as in the UI apply and a status event with origin {@code PROCESS} and this run's id is published (loop
 * protection). Closing is refused unless the step needs approval, and the process owner must be allowed to do it.
 */
@Component
public class ChangeAssessmentStatusAction implements ActionHandler {

    @Autowired
    private AssessmentRepository assessmentRepository;
    @Autowired
    private AssessmentStatusTransitionService transitions;
    @Autowired
    private ProcessPermissionService permissions;
    @Autowired
    private ReferenceResolver references;
    @Autowired
    private PlatformTransactionManager transactionManager;

    @Override
    public ActionType type() {
        return ActionType.CHANGE_ASSESSMENT_STATUS;
    }

    @Override
    public String execute(ActionInvocation invocation) {
        AssessmentStatus target = target(invocation);
        if (target == AssessmentStatus.CLOSED && invocation.mode() != ExecutionMode.APPROVAL_REQUIRED) {
            throw new ProcessActionException("Closing an assessment always requires approval");
        }
        Long assessmentId = assessmentId(invocation);
        return new TransactionTemplate(transactionManager).execute(status -> {
            Assessment assessment = assessmentRepository.findById(assessmentId)
                    .orElseThrow(() -> new ProcessActionException("The assessment " + assessmentId + " no longer exists"));
            if (!permissions.mayChangeAssessmentStatus(invocation.run().owner(), assessment, target)) {
                throw new ProcessActionException("The process owner may not change this assessment to " + target);
            }
            AssessmentStatus from = assessment.getStatus();
            if (from == target) {
                return "The assessment is already " + target;
            }
            transitions.changeStatus(assessment, target,
                    new AssessmentStatusTransitionService.Context(invocation.run().owner(), StatusChangeOrigin.PROCESS, invocation.run().runId()));
            return "Changed the assessment from " + from + " to " + target;
        });
    }

    @Override
    public String describe(ActionInvocation invocation) {
        Long id = assessmentId(invocation);
        String name = assessmentRepository.findById(id).map(Assessment::getName).orElse("#" + id);
        return "change the status of the assessment \"" + name + "\" to " + target(invocation);
    }

    private AssessmentStatus target(ActionInvocation invocation) {
        try {
            return AssessmentStatus.valueOf(String.valueOf(invocation.params().get("targetStatus")));
        } catch (IllegalArgumentException e) {
            throw new ProcessActionException("Invalid target status " + invocation.params().get("targetStatus"));
        }
    }

    /** The configured assessment, else the triggering one (or the one of the triggering task). */
    private Long assessmentId(ActionInvocation invocation) {
        ProcessContext context = invocation.context();
        if (invocation.params().get("assessment") instanceof String ref && !ref.isBlank()) {
            return references.firstId(ref, EntityType.ASSESSMENT, context)
                    .orElseThrow(() -> new ProcessActionException("No assessment found for " + ref));
        }
        if (context.assessment() != null) {
            return context.assessment().getId();
        }
        if (context.task() != null && context.task().getAssessment() != null) {
            return context.task().getAssessment().getId();
        }
        throw new ProcessActionException("There is no assessment to change in this run");
    }
}
