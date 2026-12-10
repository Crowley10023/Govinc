package com.govinc.process;

import com.govinc.process.definition.graph.ProcessGraph;
import com.govinc.process.definition.graph.ProcessGraphCodec;

import java.util.List;

/** Builds process graphs from compact JSON for the engine tests. */
final class TestGraphs {

    private static final ProcessGraphCodec CODEC = new ProcessGraphCodec();

    private TestGraphs() { }

    static String node(String id, String kind, String config) {
        return "{\"id\":\"" + id + "\",\"kind\":\"" + kind + "\",\"label\":\"" + id + "\",\"x\":0,\"y\":0,\"config\":" + config + "}";
    }

    static String edge(String from, String to, String branch) {
        return "{\"id\":\"" + from + "-" + to + "\",\"from\":\"" + from + "\",\"to\":\"" + to + "\","
                + (branch == null ? "\"branch\":null" : "\"branch\":\"" + branch + "\"") + "}";
    }

    static String json(List<String> nodes, List<String> edges) {
        return "{\"schemaVersion\":1,\"nodes\":[" + String.join(",", nodes) + "],\"edges\":[" + String.join(",", edges) + "]}";
    }

    static ProcessGraph graph(List<String> nodes, List<String> edges) {
        return CODEC.parse(json(nodes, edges));
    }

    static String trigger(String id, String event, String to) {
        return node(id, "TRIGGER", "{\"event\":\"" + event + "\",\"from\":[],\"to\":[" + (to == null ? "" : "\"" + to + "\"") + "]}");
    }

    static String createTask(String id, String mode, String title) {
        return node(id, "ACTION", "{\"action\":\"CREATE_TASK\",\"mode\":\"" + mode + "\",\"params\":{\"title\":\"" + title + "\"}}");
    }

    static String end(String id) {
        return node(id, "END", "{}");
    }

    static String action(String id, String type, String mode, String params) {
        return node(id, "ACTION", "{\"action\":\"" + type + "\",\"mode\":\"" + mode + "\",\"params\":" + params + "}");
    }
}
