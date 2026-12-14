package com.govinc.process.definition.graph;

import com.fasterxml.jackson.core.JsonFactory;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.StreamReadConstraints;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;

/**
 * Reads and writes the graph JSON. Parsing is strict (unknown properties are rejected) and bounded in size, node and
 * edge count and nesting depth, so a hostile or broken document cannot exhaust the server.
 */
@Component
public class ProcessGraphCodec {

    public static final int MAX_BYTES = 200_000;
    public static final int MAX_NODES = 200;
    public static final int MAX_EDGES = 400;

    private final ObjectMapper mapper;

    public ProcessGraphCodec() {
        JsonFactory factory = JsonFactory.builder()
                .streamReadConstraints(StreamReadConstraints.builder().maxNestingDepth(12).maxStringLength(20_000).build())
                .build();
        mapper = new ObjectMapper(factory)
                .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, true)
                .configure(DeserializationFeature.FAIL_ON_TRAILING_TOKENS, true);
    }

    public ProcessGraph parse(String json) {
        if (json == null || json.isBlank()) {
            throw new GraphFormatException("process.validation.graphEmptyJson", null);
        }
        if (json.getBytes(StandardCharsets.UTF_8).length > MAX_BYTES) {
            throw new GraphFormatException("process.validation.graphTooLarge", null, String.valueOf(MAX_BYTES / 1000));
        }
        ProcessGraph graph;
        try {
            graph = mapper.readValue(json, ProcessGraph.class);
        } catch (JsonProcessingException | RuntimeException e) {
            throw new GraphFormatException("process.validation.graphMalformed", e);
        }
        if (graph == null) {
            throw new GraphFormatException("process.validation.graphMalformed", null);
        }
        if (graph.schemaVersion() != ProcessGraph.CURRENT_SCHEMA_VERSION) {
            throw new GraphFormatException("process.validation.graphSchemaVersion", null, String.valueOf(graph.schemaVersion()));
        }
        if (graph.nodes().size() > MAX_NODES || graph.edges().size() > MAX_EDGES) {
            throw new GraphFormatException("process.validation.graphTooBig", null,
                    String.valueOf(MAX_NODES), String.valueOf(MAX_EDGES));
        }
        return graph;
    }

    public String toJson(ProcessGraph graph) {
        try {
            return mapper.writeValueAsString(graph);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Process graph could not be serialised", e);
        }
    }
}
