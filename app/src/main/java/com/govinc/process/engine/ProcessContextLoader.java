package com.govinc.process.engine;

import com.govinc.assessment.Assessment;
import com.govinc.assessment.AssessmentRepository;
import com.govinc.governance.GovernanceTask;
import com.govinc.governance.GovernanceTaskRepository;
import com.govinc.process.entity.ProcessContext;
import com.govinc.user.User;
import com.govinc.user.UserRepository;
import org.hibernate.Hibernate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.Optional;

/** Loads the entities of a run's trigger with every association the context paths and conditions read. */
@Component
public class ProcessContextLoader {

    @Autowired
    private AssessmentRepository assessmentRepository;
    @Autowired
    private GovernanceTaskRepository taskRepository;
    @Autowired
    private UserRepository userRepository;

    /** Empty when the triggering entity no longer exists. */
    @Transactional(readOnly = true)
    public Optional<ProcessContext> load(ProcessRun run) {
        User actor = run.getTriggerActorId() == null ? null : userRepository.findById(run.getTriggerActorId()).orElse(null);
        return load(run.getTriggerEntityType(), run.getTriggerEntityId(), actor)
                .map(context -> context.withTrigger(run.getTriggerFrom(), run.getTriggerTo()).withNote(run.getTriggerNote()));
    }

    /** Context for a run or a dry run on the given entity ({@code ASSESSMENT} or {@code GOVERNANCE_TASK}). */
    @Transactional(readOnly = true)
    public Optional<ProcessContext> load(String entityType, Long entityId, User actor) {
        if (entityId == null) {
            return Optional.empty();
        }
        if (TriggerInfo.ASSESSMENT.equals(entityType)) {
            return assessmentRepository.findById(entityId).map(assessment -> {
                initialize(assessment);
                return new ProcessContext(assessment, null, actor);
            });
        }
        if (TriggerInfo.GOVERNANCE_TASK.equals(entityType)) {
            return taskRepository.findById(entityId).map(task -> {
                initialize(task);
                return new ProcessContext(null, task, actor);
            });
        }
        return Optional.empty();
    }

    private static void initialize(Assessment assessment) {
        Hibernate.initialize(assessment.getUsers());
        Hibernate.initialize(assessment.getInterviewees());
        Hibernate.initialize(assessment.getExternalInterviewees());
        Hibernate.initialize(assessment.getSnapshotControls());
        if (assessment.getSecurityCatalog() != null) {
            Hibernate.initialize(assessment.getSecurityCatalog().getSecurityControls());
        }
        if (assessment.getOrgUnit() != null) {
            Hibernate.initialize(assessment.getOrgUnit().getLeader());
        }
        Hibernate.initialize(assessment.getCreatedBy());
        Hibernate.initialize(assessment.getClosedBy());
    }

    private static void initialize(GovernanceTask task) {
        Hibernate.initialize(task.getAssignedUser());
        Hibernate.initialize(task.getCreatedBy());
        Hibernate.initialize(task.getProject());
        Hibernate.initialize(task.getSecurityCatalog());
        Hibernate.initialize(task.getSecurityControl());
        Hibernate.initialize(task.getSecurityControlDomain());
        if (task.getAssessment() != null) {
            initialize(task.getAssessment());
        }
    }
}
