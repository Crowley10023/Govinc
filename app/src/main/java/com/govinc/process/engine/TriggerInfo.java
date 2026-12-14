package com.govinc.process.engine;

import com.govinc.process.definition.graph.TriggerEvent;

/**
 * A domain event reduced to what the engine needs. {@code processRunId} is the run that caused the event, if any;
 * {@code eventId} makes runs idempotent; {@code note} is the free text of a status change (CR-008 point 6), else null.
 */
public record TriggerInfo(TriggerEvent event, String entityType, Long entityId, String eventId,
                          String from, String to, Long actorId, Long processRunId, String note) {

    public static final String ASSESSMENT = "ASSESSMENT";
    public static final String GOVERNANCE_TASK = "GOVERNANCE_TASK";

    public TriggerInfo(TriggerEvent event, String entityType, Long entityId, String eventId,
                       String from, String to, Long actorId, Long processRunId) {
        this(event, entityType, entityId, eventId, from, to, actorId, processRunId, null);
    }
}
