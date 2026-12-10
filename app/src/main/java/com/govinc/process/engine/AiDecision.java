package com.govinc.process.engine;

import com.govinc.process.definition.graph.ActionType;

import java.util.Map;

/** A validated decision of the AI: an allowed action with fixed-range parameters, the AI's reason and its confidence. */
public record AiDecision(ActionType action, Map<String, Object> params, String rationale, double confidence) {
}
