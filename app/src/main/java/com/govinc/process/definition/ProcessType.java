package com.govinc.process.definition;

public enum ProcessType {
    /** Applies to all matching events. */
    GENERAL,
    /** Applies only to events of entities that belong to the assigned security catalogs. */
    SECURITY_CATALOG
}
