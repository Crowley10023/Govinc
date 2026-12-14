package com.govinc.process.engine;

/** A step failed in a way that must be visible in the run log; the message is stored on the step. */
public class ProcessActionException extends RuntimeException {

    public ProcessActionException(String message) {
        super(message);
    }

    public ProcessActionException(String message, Throwable cause) {
        super(message, cause);
    }
}
