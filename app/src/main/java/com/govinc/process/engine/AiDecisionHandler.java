package com.govinc.process.engine;

import com.govinc.process.definition.graph.GraphNode;

import java.util.List;

/**
 * Asks the AI for decisions of an AI decision node. Implementations must return only decisions that were validated
 * against the node's allowed outcomes and throw {@link ProcessActionException} when the AI is unavailable or answers
 * with anything else.
 */
public interface AiDecisionHandler {

    List<AiDecision> decide(GraphNode node, com.govinc.process.entity.ProcessContext context, RunInfo run);
}
