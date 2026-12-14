package com.govinc.process.event;

import java.util.UUID;

/** Published once for every newly created assessment (create form and campaign: one per organisation unit). */
public record AssessmentCreatedEvent(UUID eventId, Long assessmentId, Long actorId) {
}
