package com.govinc.process.event;

import java.util.UUID;

/** Published when a qualified feedback rating is stored for a control for the first time; not for a changed or removed rating. */
public record QualifiedFeedbackCreatedEvent(UUID eventId, Long assessmentId, Long controlId, String rating, Long actorId) {
}
