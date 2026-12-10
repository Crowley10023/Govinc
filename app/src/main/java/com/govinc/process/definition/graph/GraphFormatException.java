package com.govinc.process.definition.graph;

import java.util.List;

/** The graph JSON could not be read (too large, malformed, unknown fields or an unsupported schema version). */
public class GraphFormatException extends RuntimeException {

    private final String messageKey;
    private final List<String> args;

    public GraphFormatException(String messageKey, Throwable cause, String... args) {
        super(messageKey, cause);
        this.messageKey = messageKey;
        this.args = List.of(args);
    }

    public String messageKey() { return messageKey; }

    public List<String> args() { return args; }
}
