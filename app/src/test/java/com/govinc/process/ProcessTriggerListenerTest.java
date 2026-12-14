package com.govinc.process;

import com.govinc.assessment.AssessmentStatus;
import com.govinc.process.definition.graph.TriggerEvent;
import com.govinc.process.engine.ProcessEngine;
import com.govinc.process.engine.ProcessExecutor;
import com.govinc.process.engine.ProcessTriggerListener;
import com.govinc.process.engine.TriggerInfo;
import com.govinc.process.event.AssessmentCreatedEvent;
import com.govinc.process.event.AssessmentStatusChangedEvent;
import com.govinc.process.event.QualifiedFeedbackCreatedEvent;
import com.govinc.process.event.GovernanceTaskStatusChangedEvent;
import com.govinc.process.event.StatusChangeOrigin;
import com.govinc.governance.TaskStatus;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.UUID;
import java.util.concurrent.RejectedExecutionException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** CR-006 S1 / S2: the listener does nothing while the feature is off, and never lets a problem reach the committing thread. */
class ProcessTriggerListenerTest {

    private final ProcessFeatureService feature = mock(ProcessFeatureService.class);
    private final ProcessEngine engine = mock(ProcessEngine.class);
    private final ProcessExecutor executor = mock(ProcessExecutor.class);
    private final ProcessTriggerListener listener = new ProcessTriggerListener();

    @BeforeEach
    void setUp() {
        ReflectionTestUtils.setField(listener, "feature", feature);
        ReflectionTestUtils.setField(listener, "engine", engine);
        ReflectionTestUtils.setField(listener, "executor", executor);
    }

    private static AssessmentStatusChangedEvent assessmentEvent() {
        return new AssessmentStatusChangedEvent(UUID.randomUUID(), 5L, AssessmentStatus.OPEN, AssessmentStatus.REVIEW, 7L,
                StatusChangeOrigin.UI, 3L);
    }

    @Test
    void withTheFeatureOffOrTheKillSwitchOnNothingIsQueued() {
        when(feature.isAcceptingRuns()).thenReturn(false);
        listener.onAssessmentStatusChanged(assessmentEvent());
        listener.onTaskStatusChanged(new GovernanceTaskStatusChangedEvent(UUID.randomUUID(), 1L, TaskStatus.IDENTIFIED, TaskStatus.DONE, 7L,
                StatusChangeOrigin.UI, null));
        verifyNoInteractions(executor, engine);
    }

    @Test
    void anAcceptedEventIsHandedToTheExecutorAndNotRunOnTheCallingThread() {
        when(feature.isAcceptingRuns()).thenReturn(true);
        AssessmentStatusChangedEvent event = assessmentEvent();
        listener.onAssessmentStatusChanged(event);

        ArgumentCaptor<Runnable> task = ArgumentCaptor.forClass(Runnable.class);
        verify(executor).execute(task.capture());
        verifyNoInteractions(engine);

        task.getValue().run();
        ArgumentCaptor<TriggerInfo> info = ArgumentCaptor.forClass(TriggerInfo.class);
        verify(engine).handle(info.capture());
        assertThat(info.getValue()).isEqualTo(new TriggerInfo(TriggerEvent.ASSESSMENT_STATUS_CHANGED, TriggerInfo.ASSESSMENT, 5L,
                event.eventId().toString(), "OPEN", "REVIEW", 7L, 3L));
    }

    @Test
    void taskEventsCarryTheirOwnTriggerData() {
        when(feature.isAcceptingRuns()).thenReturn(true);
        GovernanceTaskStatusChangedEvent event = new GovernanceTaskStatusChangedEvent(UUID.randomUUID(), 9L, TaskStatus.IN_PROGRESS,
                TaskStatus.DONE, 7L, StatusChangeOrigin.UI, null);
        listener.onTaskStatusChanged(event);
        ArgumentCaptor<Runnable> task = ArgumentCaptor.forClass(Runnable.class);
        verify(executor).execute(task.capture());
        task.getValue().run();
        ArgumentCaptor<TriggerInfo> info = ArgumentCaptor.forClass(TriggerInfo.class);
        verify(engine).handle(info.capture());
        assertThat(info.getValue().event()).isEqualTo(TriggerEvent.GOVERNANCE_TASK_STATUS_CHANGED);
        assertThat(info.getValue().entityType()).isEqualTo(TriggerInfo.GOVERNANCE_TASK);
        assertThat(info.getValue().entityId()).isEqualTo(9L);
        assertThat(info.getValue().from()).isEqualTo("IN_PROGRESS");
        assertThat(info.getValue().to()).isEqualTo("DONE");
        assertThat(info.getValue().processRunId()).isNull();
    }

    @Test
    void createdEventsCarryTheAssessmentAsTriggerEntity() {
        when(feature.isAcceptingRuns()).thenReturn(true);
        listener.onAssessmentCreated(new AssessmentCreatedEvent(UUID.randomUUID(), 11L, 7L));
        listener.onQualifiedFeedbackCreated(new QualifiedFeedbackCreatedEvent(UUID.randomUUID(), 12L, 3L, "YES", 7L));
        ArgumentCaptor<Runnable> tasks = ArgumentCaptor.forClass(Runnable.class);
        verify(executor, org.mockito.Mockito.times(2)).execute(tasks.capture());
        tasks.getAllValues().forEach(Runnable::run);
        ArgumentCaptor<TriggerInfo> infos = ArgumentCaptor.forClass(TriggerInfo.class);
        verify(engine, org.mockito.Mockito.times(2)).handle(infos.capture());
        assertThat(infos.getAllValues()).extracting(TriggerInfo::event)
                .containsExactly(TriggerEvent.ASSESSMENT_CREATED, TriggerEvent.QUALIFIED_FEEDBACK_CREATED);
        assertThat(infos.getAllValues()).extracting(TriggerInfo::entityType).containsOnly(TriggerInfo.ASSESSMENT);
        assertThat(infos.getAllValues()).extracting(TriggerInfo::entityId).containsExactly(11L, 12L);
        assertThat(infos.getAllValues()).extracting(TriggerInfo::actorId).containsOnly(7L);
    }

    @Test
    void aFullQueueOrABrokenFeatureCheckNeverReachesTheCaller() {
        when(feature.isAcceptingRuns()).thenReturn(true);
        doThrow(new RejectedExecutionException("queue full")).when(executor).execute(any());
        assertThatCode(() -> listener.onAssessmentStatusChanged(assessmentEvent())).doesNotThrowAnyException();

        when(feature.isAcceptingRuns()).thenThrow(new IllegalStateException("database unavailable"));
        assertThatCode(() -> listener.onAssessmentStatusChanged(assessmentEvent())).doesNotThrowAnyException();
        verify(engine, never()).handle(any());
    }
}
