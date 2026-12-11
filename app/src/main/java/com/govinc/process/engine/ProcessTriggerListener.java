package com.govinc.process.engine;

import com.govinc.process.ProcessFeatureService;
import com.govinc.process.definition.graph.TriggerEvent;
import com.govinc.process.event.AssessmentStatusChangedEvent;
import com.govinc.process.event.AssessmentCreatedEvent;
import com.govinc.process.event.QualifiedFeedbackCreatedEvent;
import com.govinc.process.event.GovernanceTaskStatusChangedEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;

/**
 * Turns committed domain events into process runs. With the feature off (or the kill switch on) it does nothing; the
 * work itself happens on the bounded process executor, after the commit, so it never delays or rolls back the user's
 * action (S1, S2).
 */
@Component
public class ProcessTriggerListener {

    private static final Logger logger = LoggerFactory.getLogger(ProcessTriggerListener.class);

    @Autowired
    private ProcessFeatureService feature;
    @Autowired
    private ProcessEngine engine;
    @Autowired
    private ProcessExecutor executor;

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onAssessmentStatusChanged(AssessmentStatusChangedEvent event) {
        submit(new TriggerInfo(TriggerEvent.ASSESSMENT_STATUS_CHANGED, TriggerInfo.ASSESSMENT, event.assessmentId(),
                event.eventId().toString(), event.from().name(), event.to().name(), event.actorId(), event.processRunId(), event.note()));
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onTaskStatusChanged(GovernanceTaskStatusChangedEvent event) {
        submit(new TriggerInfo(TriggerEvent.GOVERNANCE_TASK_STATUS_CHANGED, TriggerInfo.GOVERNANCE_TASK, event.taskId(),
                event.eventId().toString(), event.from().name(), event.to().name(), event.actorId(), event.processRunId()));
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onAssessmentCreated(AssessmentCreatedEvent event) {
        submit(new TriggerInfo(TriggerEvent.ASSESSMENT_CREATED, TriggerInfo.ASSESSMENT, event.assessmentId(),
                event.eventId().toString(), null, null, event.actorId(), null));
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void onQualifiedFeedbackCreated(QualifiedFeedbackCreatedEvent event) {
        submit(new TriggerInfo(TriggerEvent.QUALIFIED_FEEDBACK_CREATED, TriggerInfo.ASSESSMENT, event.assessmentId(),
                event.eventId().toString(), null, null, event.actorId(), null));
    }

    private void submit(TriggerInfo info) {
        try {
            if (!feature.isAcceptingRuns()) {
                return;
            }
            executor.execute(() -> engine.handle(info));
        } catch (RejectedExecutionException e) {
            logger.warn("Process queue is full; the event for {} {} was not processed", info.entityType(), info.entityId());
        } catch (RuntimeException e) {
            logger.warn("Process event could not be queued: {}", e.toString());
        }
    }
}
