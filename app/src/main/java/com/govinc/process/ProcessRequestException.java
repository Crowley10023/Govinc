package com.govinc.process;

import java.util.List;

/** A request to the process API cannot be fulfilled; carries an i18n key (process.error.*) and its arguments. */
public class ProcessRequestException extends RuntimeException {

    public enum Kind { NOT_FOUND, CONFLICT, FORBIDDEN, INVALID }

    private final Kind kind;
    private final String messageKey;
    private final List<String> args;

    public ProcessRequestException(Kind kind, String messageKey, String... args) {
        super(messageKey);
        this.kind = kind;
        this.messageKey = messageKey;
        this.args = List.of(args);
    }

    public Kind kind() { return kind; }

    public String messageKey() { return messageKey; }

    public List<String> args() { return args; }
}
