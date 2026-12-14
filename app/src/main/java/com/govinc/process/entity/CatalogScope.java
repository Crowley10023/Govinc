package com.govinc.process.entity;

import com.govinc.assessment.Assessment;
import com.govinc.catalog.SecurityCatalog;
import com.govinc.catalog.SecurityControl;
import com.govinc.catalog.SecurityControlDomain;
import com.govinc.governance.GovernanceTask;

import java.util.HashSet;
import java.util.Set;

/** Which security catalogs an entity belongs to; the basis for the {@code SECURITY_CATALOG} process type. */
public final class CatalogScope {

    private CatalogScope() { }

    public static Set<Long> of(Assessment assessment) {
        Set<Long> ids = new HashSet<>();
        add(ids, assessment == null ? null : assessment.getSecurityCatalog());
        return ids;
    }

    /** A task's catalog is its own, that of its assessment, or that of its control. */
    public static Set<Long> of(GovernanceTask task) {
        Set<Long> ids = new HashSet<>();
        if (task == null) {
            return ids;
        }
        add(ids, task.getSecurityCatalog());
        ids.addAll(of(task.getAssessment()));
        ids.addAll(of(task.getSecurityControl()));
        return ids;
    }

    public static Set<Long> of(SecurityControl control) {
        Set<Long> ids = new HashSet<>();
        if (control != null && control.getSecurityCatalogs() != null) {
            control.getSecurityCatalogs().forEach(catalog -> add(ids, catalog));
        }
        return ids;
    }

    public static Set<Long> of(SecurityControlDomain domain) {
        Set<Long> ids = new HashSet<>();
        if (domain != null && domain.getSecurityControls() != null) {
            domain.getSecurityControls().forEach(control -> ids.addAll(of(control)));
        }
        return ids;
    }

    public static Set<Long> of(SecurityCatalog catalog) {
        Set<Long> ids = new HashSet<>();
        add(ids, catalog);
        return ids;
    }

    private static void add(Set<Long> ids, SecurityCatalog catalog) {
        if (catalog != null && catalog.getId() != null) {
            ids.add(catalog.getId());
        }
    }
}
