package com.govinc.macro.step;

import java.util.List;

/** A preset document is malformed or too large; carries a message key ({@code macro.validation.*}) and arguments. */
public class MacroPresetException extends RuntimeException {

    private final String messageKey;
    private final List<String> args;

    public MacroPresetException(String messageKey, String... args) {
        super(messageKey);
        this.messageKey = messageKey;
        this.args = List.of(args);
    }

    public String messageKey() {
        return messageKey;
    }

    public List<String> args() {
        return args;
    }
}
