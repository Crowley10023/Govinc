package com.govinc.process.definition.graph;

/** Events that can start a process. */
public enum TriggerEvent {
    ASSESSMENT_STATUS_CHANGED,
    GOVERNANCE_TASK_STATUS_CHANGED,
    ASSESSMENT_CREATED,
    QUALIFIED_FEEDBACK_CREATED,
    /**
     * No longer supported (CR-007): processes cannot be started manually. Kept only so that old definitions and
     * run logs stay readable; the validator rejects it and it is not offered in the editor.
     */
    @Deprecated
    MANUAL;

    @SuppressWarnings("deprecation")
    public boolean isSelectable() {
        return this != MANUAL;
    }
}
