package com.govinc.macro.step;

import java.util.ArrayList;
import java.util.List;

/** Collects the findings of one step; the step position is stamped on every finding. */
public final class MacroIssues {

    private final int step;
    private final List<MacroIssue> issues = new ArrayList<>();

    public MacroIssues(int step) {
        this.step = step;
    }

    public void add(String key, String field, String... args) {
        issues.add(new MacroIssue(key, step, field, List.of(args)));
    }

    public boolean isEmpty() {
        return issues.isEmpty();
    }

    public List<MacroIssue> all() {
        return issues;
    }
}
