package com.govinc.macro.step;

/** The kinds of entities a macro field can refer to; {@code path} is the segment of {@code /api/macros/lookups/{path}}. */
public enum MacroLookup {
    CATALOG("catalogs"),
    ORG_UNIT("orgUnits"),
    COMPLIANCE_CHECK("complianceChecks"),
    PREDECESSOR("predecessors"),
    ORG_SERVICE("orgServices"),
    USER("users");

    private final String path;

    MacroLookup(String path) {
        this.path = path;
    }

    public String path() {
        return path;
    }

    public static MacroLookup ofPath(String path) {
        for (MacroLookup lookup : values()) {
            if (lookup.path.equals(path)) {
                return lookup;
            }
        }
        return null;
    }
}
