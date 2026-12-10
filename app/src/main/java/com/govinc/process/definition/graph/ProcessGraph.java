package com.govinc.process.definition.graph;

import java.util.List;
import java.util.Optional;

/** The graph JSON of a process version: the single source of truth of a definition. */
public record ProcessGraph(int schemaVersion, List<GraphNode> nodes, List<GraphEdge> edges) {

    public static final int CURRENT_SCHEMA_VERSION = 1;

    public ProcessGraph {
        nodes = nodes == null ? List.of() : List.copyOf(nodes);
        edges = edges == null ? List.of() : List.copyOf(edges);
    }

    public Optional<GraphNode> node(String id) {
        return nodes.stream().filter(n -> n.id() != null && n.id().equals(id)).findFirst();
    }

    public List<GraphNode> nodesOfKind(NodeKind kind) {
        return nodes.stream().filter(n -> n.kind() == kind).toList();
    }

    public List<GraphEdge> outgoing(String nodeId) {
        return edges.stream().filter(e -> e.from() != null && e.from().equals(nodeId)).toList();
    }
}
