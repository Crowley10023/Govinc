package com.govinc.process.engine;

import com.govinc.process.definition.graph.ActionType;

/** Implements one {@link ActionType}. A failure is reported by throwing {@link ProcessActionException}. */
public interface ActionHandler {

    ActionType type();

    /** Runs the action and returns a short summary for the run log. */
    String execute(ActionInvocation invocation);

    /** Side-effect-free description of what {@link #execute} would do; used by the dry run. */
    String describe(ActionInvocation invocation);
}
