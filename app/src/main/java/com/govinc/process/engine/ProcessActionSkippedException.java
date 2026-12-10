package com.govinc.process.engine;

/**
 * An action decided not to run because its precondition is missing (for example a task without a creator). The step is
 * recorded as SKIPPED with the message and the process continues; it is neither a failure nor a success.
 */
public class ProcessActionSkippedException extends RuntimeException {

    public ProcessActionSkippedException(String message) {
        super(message);
    }
}
