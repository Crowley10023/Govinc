package com.govinc.macro.web;

import com.fasterxml.jackson.core.JsonFactory;
import com.fasterxml.jackson.core.StreamReadConstraints;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.govinc.macro.service.MacroDraft;
import com.govinc.macro.service.MacroRequestException;
import com.govinc.macro.service.MacroRequestException.Kind;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Strict, bounded reading of the request bodies of the macro API (unknown properties are rejected). */
@Component
public class MacroRequestParser {

    private static final int MAX_BODY_CHARS = 400_000;
    private static final Set<String> DRAFT_KEYS = Set.of("name", "description", "icon", "active", "steps");
    private static final Set<String> STEP_KEYS = Set.of("type", "presets");

    private final ObjectMapper mapper;

    public MacroRequestParser() {
        JsonFactory factory = JsonFactory.builder()
                .streamReadConstraints(StreamReadConstraints.builder().maxNestingDepth(10).maxStringLength(20_000).build())
                .build();
        mapper = new ObjectMapper(factory).configure(DeserializationFeature.FAIL_ON_TRAILING_TOKENS, true);
    }

    /** {@code {"name", "description", "icon", "active", "steps": [{"type", "presets"}]}}; {@code active} defaults to true. */
    public MacroDraft draft(String body) {
        JsonNode root = object(body, DRAFT_KEYS);
        List<MacroDraft.StepDraft> steps = new ArrayList<>();
        JsonNode stepsNode = root.get("steps");
        if (stepsNode != null && !stepsNode.isNull()) {
            if (!stepsNode.isArray()) {
                throw malformed();
            }
            for (JsonNode step : stepsNode) {
                if (!step.isObject() || hasUnknown(step, STEP_KEYS) || (step.get("type") != null && !step.get("type").isTextual())) {
                    throw malformed();
                }
                steps.add(new MacroDraft.StepDraft(text(step, "type"), step.get("presets")));
            }
        }
        JsonNode active = root.get("active");
        if (active != null && !active.isNull() && !active.isBoolean()) {
            throw malformed();
        }
        return new MacroDraft(text(root, "name"), text(root, "description"), text(root, "icon"),
                active == null || active.isNull() || active.booleanValue(), steps);
    }

    /** Request of the AI draft: {@code {"step": 3, "purpose": "assessment", "answers": {...}}}. */
    public record EmailDraftRequest(int step, String purpose, Map<Integer, Map<String, JsonNode>> answers) { }

    public EmailDraftRequest emailDraft(String body) {
        JsonNode root = object(body, Set.of("step", "purpose", "answers"));
        JsonNode step = root.get("step");
        if (step == null || !step.isIntegralNumber() || !step.canConvertToInt()) {
            throw malformed();
        }
        String purpose = text(root, "purpose");
        return new EmailDraftRequest(step.intValue(), purpose, answersFrom(root.get("answers")));
    }

    /** {@code {"answers": {"<step position>": {"<field>": <value>}}}}; an empty body means no answers. */
    public Map<Integer, Map<String, JsonNode>> answers(String body) {
        Map<Integer, Map<String, JsonNode>> answers = new LinkedHashMap<>();
        if (body == null || body.isBlank()) {
            return answers;
        }
        JsonNode root = object(body, Set.of("answers"));
        return answersFrom(root.get("answers"));
    }

    private Map<Integer, Map<String, JsonNode>> answersFrom(JsonNode node) {
        Map<Integer, Map<String, JsonNode>> answers = new LinkedHashMap<>();
        if (node == null || node.isNull()) {
            return answers;
        }
        if (!node.isObject()) {
            throw malformed();
        }
        Iterator<Map.Entry<String, JsonNode>> steps = node.fields();
        while (steps.hasNext()) {
            Map.Entry<String, JsonNode> step = steps.next();
            if (!step.getKey().matches("\\d{1,3}") || !step.getValue().isObject()) {
                throw malformed();
            }
            Map<String, JsonNode> values = new LinkedHashMap<>();
            step.getValue().fields().forEachRemaining(e -> values.put(e.getKey(), e.getValue()));
            answers.put(Integer.valueOf(step.getKey()), values);
        }
        return answers;
    }

    /** New organizational unit of the create step: {@code {"name": "...", "parentId": 3}}; the parent is optional. */
    public record OrgUnitRequest(String name, Long parentId) { }

    public OrgUnitRequest orgUnit(String body) {
        JsonNode root = object(body, Set.of("name", "parentId"));
        String name = text(root, "name");
        JsonNode parent = root.get("parentId");
        if (parent != null && !parent.isNull() && !(parent.isIntegralNumber() && parent.canConvertToLong())) {
            throw malformed();
        }
        return new OrgUnitRequest(name, parent == null || parent.isNull() ? null : parent.longValue());
    }

    /** {@code {"macroIds": [1, 2]}} */
    public List<Long> macroIds(String body) {
        JsonNode root = object(body, Set.of("macroIds"));
        JsonNode ids = root.get("macroIds");
        if (ids == null || !ids.isArray() || ids.size() > 1000) {
            throw malformed();
        }
        List<Long> result = new ArrayList<>();
        for (JsonNode id : ids) {
            if (!id.isIntegralNumber() || !id.canConvertToLong()) {
                throw malformed();
            }
            result.add(id.longValue());
        }
        return result;
    }

    private JsonNode object(String body, Set<String> allowed) {
        if (body == null || body.isBlank()) {
            throw malformed();
        }
        if (body.length() > MAX_BODY_CHARS) {
            throw new MacroRequestException(Kind.INVALID, "macro.error.requestTooLarge");
        }
        JsonNode root;
        try {
            root = mapper.readTree(body);
        } catch (Exception e) {
            throw malformed();
        }
        if (root == null || !root.isObject() || hasUnknown(root, allowed)) {
            throw malformed();
        }
        return root;
    }

    private static boolean hasUnknown(JsonNode node, Set<String> allowed) {
        Iterator<String> names = node.fieldNames();
        while (names.hasNext()) {
            if (!allowed.contains(names.next())) {
                return true;
            }
        }
        return false;
    }

    private static String text(JsonNode node, String name) {
        JsonNode value = node.get(name);
        if (value == null || value.isNull()) {
            return null;
        }
        if (!value.isTextual()) {
            throw malformed();
        }
        return value.textValue();
    }

    private static MacroRequestException malformed() {
        return new MacroRequestException(Kind.INVALID, "macro.error.requestMalformed");
    }
}
