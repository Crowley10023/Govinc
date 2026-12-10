package com.govinc.process.definition.graph;

import java.util.Collections;
import java.util.List;
import java.util.Map;

/** One node. {@code config} holds the kind-specific settings; the validator checks them, there is no free-form code. */
public record GraphNode(String id, NodeKind kind, String label, double x, double y, Map<String, Object> config) {

    public GraphNode {
        config = config == null ? Map.of() : config;
    }

    public String text(String key) {
        Object value = config.get(key);
        return value instanceof String s ? s : null;
    }

    public List<String> textList(String key) {
        Object value = config.get(key);
        if (!(value instanceof List<?> list)) {
            return Collections.emptyList();
        }
        return list.stream().filter(String.class::isInstance).map(String.class::cast).toList();
    }
}
