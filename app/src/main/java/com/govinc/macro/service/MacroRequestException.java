package com.govinc.macro.service;

import com.govinc.macro.step.MacroIssue;

import java.util.List;

/**
 * A macro request cannot be fulfilled. {@code messageKey} is an i18n key ({@code macro.error.*}) with arguments;
 * {@code issues} lists the findings of a validation failure (may be empty). The web layer maps the kind to an HTTP status.
 */
public class MacroRequestException extends RuntimeException {

    public enum Kind { NOT_FOUND, CONFLICT, FORBIDDEN, INVALID, UNPROCESSABLE, UNAVAILABLE }

    private final Kind kind;
    private final String messageKey;
    private final List<String> args;
    private final List<MacroIssue> issues;

    public MacroRequestException(Kind kind, String messageKey, String... args) {
        this(kind, messageKey, List.of(), args);
    }

    public MacroRequestException(Kind kind, String messageKey, List<MacroIssue> issues, String... args) {
        super(messageKey);
        this.kind = kind;
        this.messageKey = messageKey;
        this.args = List.of(args);
        this.issues = List.copyOf(issues);
    }

    public Kind kind() { return kind; }

    public String messageKey() { return messageKey; }

    public List<String> args() { return args; }

    public List<MacroIssue> issues() { return issues; }
}
