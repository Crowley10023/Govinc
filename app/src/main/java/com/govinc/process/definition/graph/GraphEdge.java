package com.govinc.process.definition.graph;

/** A directed edge; {@code branch} is "true" or "false" on the outgoing edges of a condition. */
public record GraphEdge(String id, String from, String to, String branch) {
}
