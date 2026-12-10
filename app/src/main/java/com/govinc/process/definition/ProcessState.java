package com.govinc.process.definition;

/**
 * State of a process definition and of each of its versions. A definition is ACTIVE while one of its versions is
 * ACTIVE; a version is editable only while it is a DRAFT.
 */
public enum ProcessState {
    DRAFT,
    ACTIVE,
    INACTIVE
}
