package com.govinc.macro;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.govinc.macro.step.MacroNamePlaceholders;
import com.govinc.macro.step.MacroPresetCodec;
import com.govinc.macro.step.MacroPresetException;
import com.govinc.macro.step.StepPresets;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** CR-007 C7-61: preset JSON schema v1 (strict parsing, 20 KB limit) and the name placeholders. */
class MacroPresetCodecTest {

    private final MacroPresetCodec codec = new MacroPresetCodec();
    private final ObjectMapper mapper = new ObjectMapper();

    private String error(String json) {
        return ((MacroPresetException) catchError(json)).messageKey();
    }

    private Throwable catchError(String json) {
        try {
            codec.parse(json);
        } catch (MacroPresetException e) {
            return e;
        }
        throw new AssertionError("expected a MacroPresetException for " + json);
    }

    @Test
    void parsesTheSchemaAndWritesItCanonically() {
        StepPresets presets = codec.parse("{\"fields\":{\"name\":{\"value\":\"Plan {year}\",\"mode\":\"DEFAULT\"},"
                + "\"orgUnit\":{\"mode\":\"ASK\",\"value\":5},\"users\":{\"mode\":\"FIXED\"}},\"schemaVersion\":1}");
        assertThat(presets.schemaVersion()).isEqualTo(1);
        assertThat(presets.fields().keySet()).containsExactly("name", "orgUnit", "users");
        assertThat(presets.get("name").value().textValue()).isEqualTo("Plan {year}");
        assertThat(presets.get("orgUnit").hasValue()).as("the value of an ASK field is dropped").isFalse();
        assertThat(presets.get("users").hasValue()).as("FIXED without value = none").isFalse();
        assertThat(codec.toJson(presets)).isEqualTo("{\"schemaVersion\":1,\"fields\":{\"name\":{\"mode\":\"DEFAULT\",\"value\":\"Plan {year}\"},"
                + "\"orgUnit\":{\"mode\":\"ASK\"},\"users\":{\"mode\":\"FIXED\"}}}");
        assertThat(codec.parse(codec.toJson(presets)).fields()).hasSameSizeAs(presets.fields());
    }

    @Test
    void rejectsEveryDeviationFromTheSchema() {
        Map<String, String> cases = Map.ofEntries(
                Map.entry("", "macro.validation.presetsMalformed"),
                Map.entry("{", "macro.validation.presetsMalformed"),
                Map.entry("[]", "macro.validation.presetsMalformed"),
                Map.entry("{\"schemaVersion\":1,\"fields\":{}} x", "macro.validation.presetsMalformed"),
                Map.entry("{\"schemaVersion\":1}", "macro.validation.presetsMalformed"),
                Map.entry("{\"schemaVersion\":1,\"fields\":[]}", "macro.validation.presetsMalformed"),
                Map.entry("{\"schemaVersion\":1,\"fields\":{\"a\":\"ASK\"}}", "macro.validation.presetsMalformed"),
                Map.entry("{\"schemaVersion\":2,\"fields\":{}}", "macro.validation.presetsSchemaVersion"),
                Map.entry("{\"schemaVersion\":\"1\",\"fields\":{}}", "macro.validation.presetsSchemaVersion"),
                Map.entry("{\"fields\":{}}", "macro.validation.presetsSchemaVersion"),
                Map.entry("{\"schemaVersion\":1,\"fields\":{},\"extra\":true}", "macro.validation.fieldUnknown"),
                Map.entry("{\"schemaVersion\":1,\"fields\":{\"a\":{\"mode\":\"ASK\",\"label\":\"x\"}}}", "macro.validation.fieldUnknown"),
                Map.entry("{\"schemaVersion\":1,\"fields\":{\"a\":{\"mode\":\"ask\"}}}", "macro.validation.fieldModeInvalid"),
                Map.entry("{\"schemaVersion\":1,\"fields\":{\"a\":{}}}", "macro.validation.fieldModeInvalid"),
                Map.entry("{\"schemaVersion\":1,\"fields\":{\"a\":{\"mode\":\"OPTIONAL\"}}}", "macro.validation.fieldModeInvalid"));
        cases.forEach((json, key) -> assertThat(((MacroPresetException) catchError(json)).messageKey()).as(json).isEqualTo(key));
    }

    @Test
    void theDocumentIsLimitedTo20KbAndABoundedDepth() throws Exception {
        assertThat(MacroPresetCodec.MAX_BYTES).isEqualTo(20 * 1024);
        assertThat(codec.parse(fieldsDocument(800)).fields()).hasSize(800);
        String tooLarge = fieldsDocument(1000);
        assertThat(tooLarge.getBytes(java.nio.charset.StandardCharsets.UTF_8).length).isGreaterThan(MacroPresetCodec.MAX_BYTES);
        MacroPresetException e = (MacroPresetException) catchError(tooLarge);
        assertThat(e.messageKey()).isEqualTo("macro.validation.presetsTooLarge");
        assertThat(e.args()).containsExactly("20");
        StringBuilder deep = new StringBuilder("{\"schemaVersion\":1,\"fields\":{\"a\":{\"mode\":\"FIXED\",\"value\":");
        deep.append("[".repeat(30)).append("]".repeat(30)).append("}}}");
        assertThat(((MacroPresetException) catchError(deep.toString())).messageKey()).isEqualTo("macro.validation.presetsMalformed");
        assertThat(error("not json")).isEqualTo("macro.validation.presetsMalformed");
    }

    private String fieldsDocument(int fields) throws Exception {
        ObjectNode root = mapper.createObjectNode();
        root.put("schemaVersion", 1);
        ObjectNode node = root.putObject("fields");
        for (int i = 0; i < fields; i++) {
            node.putObject("f" + i).put("mode", "ASK");
        }
        return root.toString();
    }

    @Test
    void namePlaceholdersAreRecognisedAndResolved() {
        assertThat(MacroNamePlaceholders.NAMES).containsExactly("date", "year", "month", "orgUnit", "catalog", "user");
        assertThat(MacroNamePlaceholders.unknown("A {year} {quarter} {} {orgUnit}")).containsExactly("{quarter}", "{}");
        assertThat(MacroNamePlaceholders.unknown("plain text")).isEmpty();
        assertThat(MacroNamePlaceholders.used("{year}/{orgUnit}/{x}/{year}")).containsExactly("year", "orgUnit");
        Map<String, String> values = Map.of("date", "2026-12-10", "year", "2026", "month", "12", "orgUnit", "Unit $1 {x}",
                "catalog", "ISO", "user", "Ada Admin");
        assertThat(MacroNamePlaceholders.resolve("{date}|{year}|{month}|{orgUnit}|{catalog}|{user}|{other}", values))
                .isEqualTo("2026-12-10|2026|12|Unit $1 {x}|ISO|Ada Admin|{other}");
        assertThat(MacroNamePlaceholders.resolve("{orgUnit}", Map.of())).isEmpty();
    }
}
