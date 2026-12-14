package com.govinc.process.definition.graph;

import java.util.List;

/** One finding of the validator: an i18n key, the node it concerns (null for graph-level findings) and its arguments. */
public record ValidationIssue(String messageKey, String nodeId, List<String> args) {

    public ValidationIssue {
        args = args == null ? List.of() : List.copyOf(args);
    }

    public static ValidationIssue of(String messageKey, String nodeId, String... args) {
        return new ValidationIssue(messageKey, nodeId, List.of(args));
    }
}
