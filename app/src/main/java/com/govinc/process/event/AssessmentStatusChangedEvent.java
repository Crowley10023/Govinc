package com.govinc.process.event;

import com.govinc.assessment.AssessmentStatus;
import java.util.UUID;

/**
 * Published by {@code AssessmentStatusTransitionService} inside the transition's transaction, once per real status
 * change. Listeners that must not run on a rolled-back change use {@code @TransactionalEventListener(AFTER_COMMIT)}.
 * {@code note} is the optional free text of the person who changed the status (CR-008 point 6, "return for rework").
 */
public record AssessmentStatusChangedEvent(UUID eventId, Long assessmentId, AssessmentStatus from, AssessmentStatus to,
                                           Long actorId, StatusChangeOrigin origin, Long processRunId, String note) {

    public AssessmentStatusChangedEvent(UUID eventId, Long assessmentId, AssessmentStatus from, AssessmentStatus to,
                                        Long actorId, StatusChangeOrigin origin, Long processRunId) {
        this(eventId, assessmentId, from, to, actorId, origin, processRunId, null);
    }
}
