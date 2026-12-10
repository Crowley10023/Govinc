package com.govinc;

import com.govinc.entity.GeneralConfig;
import com.govinc.governance.GovernanceTask;
import com.govinc.governance.GovernanceTaskRepository;
import com.govinc.process.definition.ProcessDefinition;
import com.govinc.process.definition.ProcessDefinitionRepository;
import com.govinc.process.definition.ProcessDefinitionService;
import com.govinc.process.definition.ProcessState;
import com.govinc.process.definition.ProcessType;
import com.govinc.process.definition.ReviewProcessSeeder;
import com.govinc.process.engine.ProcessRun;
import com.govinc.process.engine.ProcessRunRepository;
import com.govinc.process.engine.ProcessStepRun;
import com.govinc.process.engine.ProcessStepRunRepository;
import com.govinc.process.engine.RunStatus;
import com.govinc.process.engine.TriggerInfo;
import com.govinc.repository.GeneralConfigRepository;
import com.govinc.service.GeneralConfigService;
import com.govinc.user.User;
import com.govinc.user.UserRepository;
import org.springframework.context.ApplicationContext;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Duration;
import java.util.List;
import java.util.Optional;

import static org.awaitility.Awaitility.await;

/**
 * CR-007 C7-31: the review task is no longer created by the status transition but by the seeded process
 * "Assessment ready for review", which runs asynchronously after the commit. Tests that observe the task activate the
 * seeded process (the context was seeded without an administrator, so it starts inactive) and wait for its run.
 */
final class ReviewProcessTestSupport {

    private ReviewProcessTestSupport() { }

    /** Makes the seeded process active, owned by the given administrator (seeding it first if needed). */
    static ProcessDefinition activateSeededProcess(ApplicationContext context, Long adminId) {
        ProcessDefinitionRepository definitions = context.getBean(ProcessDefinitionRepository.class);
        ProcessDefinitionService service = context.getBean(ProcessDefinitionService.class);
        User admin = context.getBean(UserRepository.class).findById(adminId).orElseThrow();
        Optional<ProcessDefinition> existing = definitions.findByTypeAndNameIgnoreCase(ProcessType.GENERAL, ReviewProcessSeeder.NAME);
        if (existing.isEmpty()) {
            GeneralConfigService configService = context.getBean(GeneralConfigService.class);
            GeneralConfig config = configService.getOrCreate();
            config.setReviewProcessSeeded(false);
            context.getBean(GeneralConfigRepository.class).save(config);
            context.getBean(ReviewProcessSeeder.class).seedIfNeeded();
            existing = definitions.findByTypeAndNameIgnoreCase(ProcessType.GENERAL, ReviewProcessSeeder.NAME);
        }
        ProcessDefinition definition = existing.orElseThrow();
        if (definition.getState() != ProcessState.ACTIVE) {
            service.activate(definition.getId(), admin);
        }
        return definitions.findById(definition.getId()).orElseThrow();
    }

    /** The finished run of the seeded process for the assessment; waits for the asynchronous execution. */
    static ProcessRun awaitFinishedRun(ApplicationContext context, Long assessmentId) {
        ProcessRunRepository runs = context.getBean(ProcessRunRepository.class);
        return await().atMost(Duration.ofSeconds(15)).pollInterval(Duration.ofMillis(100)).until(
                () -> runs.findByTriggerEntityTypeAndTriggerEntityIdOrderByStartedAtDesc(TriggerInfo.ASSESSMENT, assessmentId).stream()
                        .filter(run -> run.getFinishedAt() != null && run.getDefinition().getName().startsWith(ReviewProcessSeeder.NAME))
                        .findFirst().orElse(null),
                run -> run != null);
    }

    static List<ProcessStepRun> steps(ApplicationContext context, ProcessRun run) {
        return context.getBean(ProcessStepRunRepository.class).findByRunIdOrderBySequenceAsc(run.getId());
    }

    /** The review tasks of the assessment once its run has finished (empty when the process created none). */
    static List<GovernanceTask> tasksAfterRun(ApplicationContext context, Long assessmentId) {
        ProcessRun run = awaitFinishedRun(context, assessmentId);
        if (run.getStatus() != RunStatus.SUCCEEDED) {
            throw new AssertionError("The review process run ended " + run.getStatus() + ": " + run.getError());
        }
        return tasksOf(context, assessmentId);
    }

    static List<GovernanceTask> tasksOf(ApplicationContext context, Long assessmentId) {
        TransactionTemplate tx = new TransactionTemplate(context.getBean(PlatformTransactionManager.class));
        tx.setReadOnly(true);
        return tx.execute(status -> context.getBean(GovernanceTaskRepository.class).findAll().stream()
                .filter(t -> t.getAssessment() != null && assessmentId.equals(t.getAssessment().getId()))
                .peek(t -> { t.getAssignedUser(); t.getCreatedBy(); })
                .toList());
    }
}
