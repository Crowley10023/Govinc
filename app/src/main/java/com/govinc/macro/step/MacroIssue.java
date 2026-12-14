package com.govinc.macro.step;

import java.util.List;

/**
 * A finding about a macro, a step or an answer. {@code key} is a message key, {@code args} its arguments (already
 * translated where they name a field), {@code step} the 1-based step position and {@code field} the field name; both
 * are null when the finding concerns the whole macro.
 */
public record MacroIssue(String key, Integer step, String field, List<String> args) {

    public static MacroIssue of(String key, String... args) {
        return new MacroIssue(key, null, null, List.of(args));
    }

    public MacroIssue atStep(Integer position) {
        return new MacroIssue(key, position, field, args);
    }
}
