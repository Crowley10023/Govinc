package com.govinc.macro.step;

import com.fasterxml.jackson.core.JsonFactory;
import com.fasterxml.jackson.core.StreamReadConstraints;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/**
 * Preset JSON schema, version 1, of one macro step:
 * <pre>{"schemaVersion": 1, "fields": {"&lt;field&gt;": {"mode": "FIXED|DEFAULT|ASK", "value": &lt;json&gt;}}}</pre>
 * Parsing is strict (unknown properties, unknown modes and wrong shapes are rejected) and bounded: at most
 * {@value #MAX_BYTES} bytes and a small nesting depth, so a hostile document cannot exhaust the server. The value of an
 * ASK field is dropped. Which fields exist and which value types they take is decided by the step handler.
 */
@Component
public class MacroPresetCodec {

    public static final int SCHEMA_VERSION = 1;
    public static final int MAX_BYTES = 20 * 1024;

    private static final Set<String> TOP_LEVEL = Set.of("schemaVersion", "fields");
    private static final Set<String> FIELD_LEVEL = Set.of("mode", "value");

    private final ObjectMapper mapper;

    public MacroPresetCodec() {
        JsonFactory factory = JsonFactory.builder()
                .streamReadConstraints(StreamReadConstraints.builder().maxNestingDepth(6).maxStringLength(8_000).build())
                .build();
        mapper = new ObjectMapper(factory).configure(DeserializationFeature.FAIL_ON_TRAILING_TOKENS, true);
    }

    /** Reads a stored auxiliary document (the interviewees of a macro) with the same bounds; malformed = {@link MacroPresetException}. */
    public JsonNode readTree(String json) {
        try {
            return mapper.readTree(json);
        } catch (Exception e) {
            throw new MacroPresetException("macro.validation.recipientsShape");
        }
    }

    public StepPresets parse(String json) {
        if (json == null || json.isBlank()) {
            throw new MacroPresetException("macro.validation.presetsMalformed");
        }
        if (json.getBytes(StandardCharsets.UTF_8).length > MAX_BYTES) {
            throw new MacroPresetException("macro.validation.presetsTooLarge", String.valueOf(MAX_BYTES / 1024));
        }
        JsonNode root;
        try {
            root = mapper.readTree(json);
        } catch (Exception e) {
            throw new MacroPresetException("macro.validation.presetsMalformed");
        }
        return parse(root);
    }

    public StepPresets parse(JsonNode root) {
        if (root == null || !root.isObject()) {
            throw new MacroPresetException("macro.validation.presetsMalformed");
        }
        rejectUnknown(root, TOP_LEVEL);
        JsonNode version = root.get("schemaVersion");
        if (version == null || !version.isInt() || version.intValue() != SCHEMA_VERSION) {
            throw new MacroPresetException("macro.validation.presetsSchemaVersion", version == null ? "" : version.asText());
        }
        JsonNode fields = root.get("fields");
        if (fields == null || !fields.isObject()) {
            throw new MacroPresetException("macro.validation.presetsMalformed");
        }
        Map<String, FieldPreset> parsed = new LinkedHashMap<>();
        Iterator<Map.Entry<String, JsonNode>> it = fields.fields();
        while (it.hasNext()) {
            Map.Entry<String, JsonNode> entry = it.next();
            JsonNode field = entry.getValue();
            if (!field.isObject()) {
                throw new MacroPresetException("macro.validation.presetsMalformed");
            }
            rejectUnknown(field, FIELD_LEVEL);
            JsonNode mode = field.get("mode");
            MacroFieldMode parsedMode = null;
            if (mode != null && mode.isTextual()) {
                try {
                    parsedMode = MacroFieldMode.valueOf(mode.textValue());
                } catch (IllegalArgumentException ignored) {
                    // reported below
                }
            }
            if (parsedMode == null) {
                throw new MacroPresetException("macro.validation.fieldModeInvalid", entry.getKey());
            }
            JsonNode value = parsedMode == MacroFieldMode.ASK ? null : field.get("value");
            parsed.put(entry.getKey(), new FieldPreset(parsedMode, value == null || value.isNull() ? null : value));
        }
        return new StepPresets(SCHEMA_VERSION, parsed);
    }

    /** Canonical JSON of a parsed document; this is what is stored. */
    public String toJson(StepPresets presets) {
        ObjectNode root = JsonNodeFactory.instance.objectNode();
        root.put("schemaVersion", presets.schemaVersion());
        ObjectNode fields = root.putObject("fields");
        presets.fields().forEach((name, preset) -> {
            ObjectNode field = fields.putObject(name);
            field.put("mode", preset.mode().name());
            if (preset.hasValue()) {
                field.set("value", preset.value());
            }
        });
        return root.toString();
    }

    private static void rejectUnknown(JsonNode node, Set<String> allowed) {
        Iterator<String> names = node.fieldNames();
        while (names.hasNext()) {
            String name = names.next();
            if (!allowed.contains(name)) {
                throw new MacroPresetException("macro.validation.fieldUnknown", name);
            }
        }
    }
}
