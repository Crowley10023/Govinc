package com.govinc.process.entity;

import java.util.Set;

/** Existence and catalog-membership checks used when a process definition is validated. */
public interface ReferenceChecker {

    boolean exists(EntityRef ref);

    /** True when the entity belongs to at least one of the catalogs (entities without a catalog relation always do). */
    boolean belongsToCatalogs(EntityRef ref, Set<Long> catalogIds);
}
