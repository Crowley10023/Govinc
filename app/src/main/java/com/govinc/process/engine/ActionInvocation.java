package com.govinc.process.engine;

import com.govinc.process.definition.graph.ActionType;
import com.govinc.process.definition.graph.ExecutionMode;
import com.govinc.process.entity.ProcessContext;

import java.util.Map;

/** One action to run (or to describe in a dry run) with its parameters from the graph or from a validated AI decision. */
public record ActionInvocation(ActionType action, Map<String, Object> params, ProcessContext context, RunInfo run, ExecutionMode mode) {
}
