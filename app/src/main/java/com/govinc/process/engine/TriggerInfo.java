package com.govinc.process.engine;

import com.govinc.process.definition.graph.TriggerEvent;

/**
 * A domain event reduced to what the engine needs. {@code processRunId} is the run that caused the event, if any;
 * {@code eventId} makes runs idempotent.
 */
public record TriggerInfo(TriggerEvent event, String entityType, Long entityId, String eventId,
                          String from, String to, Long actorId, Long processRunId) {

    public static final String ASSESSMENT = "ASSESSMENT";
    public static final String GOVERNANCE_TASK = "GOVERNANCE_TASK";
}
