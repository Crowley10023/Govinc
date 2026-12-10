package com.govinc.process.definition.graph;

/** Events that can start a process. */
public enum TriggerEvent {
    ASSESSMENT_STATUS_CHANGED,
    GOVERNANCE_TASK_STATUS_CHANGED,
    ASSESSMENT_CREATED,
    QUALIFIED_FEEDBACK_CREATED,
    MANUAL
}
