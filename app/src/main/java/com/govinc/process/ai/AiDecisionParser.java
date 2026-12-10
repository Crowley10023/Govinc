package com.govinc.process.ai;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.govinc.process.definition.graph.ActionType;
import com.govinc.process.definition.graph.GraphNode;
import com.govinc.process.engine.AiDecision;
import com.govinc.process.engine.ProcessActionException;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Validates the AI's answer against the allowed outcomes the designer selected (CR-006 AI rules). The AI may only
 * choose one of the allowed actions and may only write the free-text fields of that action; recipients, assignees,
 * statuses, links and every id come from the definition, never from the AI. Anything else - unknown action, unknown
 * field, an id, wrong types, out-of-range confidence, invalid JSON - rejects the whole answer. Error messages never
 * contain the AI's text.
 */
public final class AiDecisionParser {

    public static final int MAX_DECISIONS = 10;
    public static final int MAX_RATIONALE = 500;

    /** One outcome the designer allowed, with its fixed parameters. */
    public record AllowedOutcome(ActionType action, Map<String, Object> params) { }

    /** The free-text fields the AI may write per action. */
    private static final Map<ActionType, Map<String, Integer>> TEXT_FIELDS = Map.of(
            ActionType.CREATE_TASK, Map.of("title", 255, "description", 5000),
            ActionType.SEND_EMAIL, Map.of("subject", 200, "body", 10_000),
            ActionType.CHANGE_ASSESSMENT_STATUS, Map.of(),
            ActionType.CHANGE_TASK_STATUS, Map.of());

    private static final Set<String> DECISION_KEYS = Set.of("action", "params", "rationale", "confidence");
    private static final String SELECTOR = "targetStatus";
    /** Same key as {@code SendEmailAction.AI_GENERATED}: the action handlers add a visible notice to AI-written text. */
    public static final String AI_GENERATED = "aiGenerated";

    private final ObjectMapper mapper = new ObjectMapper()
            .enable(com.fasterxml.jackson.databind.DeserializationFeature.FAIL_ON_TRAILING_TOKENS);

    /** The allowed outcomes of an AI decision node. */
    @SuppressWarnings("unchecked")
    public static List<AllowedOutcome> allowedOutcomes(GraphNode node) {
        List<AllowedOutcome> result = new ArrayList<>();
        if (node.config().get("allowedOutcomes") instanceof List<?> list) {
            for (Object entry : list) {
                if (entry instanceof Map<?, ?> map && map.get("action") instanceof String action) {
                    Object params = map.get("params");
                    result.add(new AllowedOutcome(ActionType.valueOf(action),
                            params instanceof Map<?, ?> p ? (Map<String, Object>) p : Map.of()));
                }
            }
        }
        return result;
    }

    public List<AiDecision> parse(String response, List<AllowedOutcome> allowed) {
        JsonNode root = readRoot(response);
        if (!root.isObject() || root.size() != 1 || !root.has("decisions") || !root.get("decisions").isArray()) {
            throw rejected("the answer does not have the form {\"decisions\": [...]}");
        }
        JsonNode decisions = root.get("decisions");
        if (decisions.size() > MAX_DECISIONS) {
            throw rejected("more than " + MAX_DECISIONS + " decisions");
        }
        List<AiDecision> result = new ArrayList<>();
        for (JsonNode decision : decisions) {
            result.add(parseDecision(decision, allowed));
        }
        return result;
    }

    private AiDecision parseDecision(JsonNode node, List<AllowedOutcome> allowed) {
        if (!node.isObject()) {
            throw rejected("a decision is not an object");
        }
        for (Iterator<String> names = node.fieldNames(); names.hasNext(); ) {
            if (!DECISION_KEYS.contains(names.next())) {
                throw rejected("a decision contains an unknown field");
            }
        }
        if (!node.hasNonNull("action") || !node.get("action").isTextual()) {
            throw rejected("a decision has no action");
        }
        ActionType action;
        try {
            action = ActionType.valueOf(node.get("action").asText());
        } catch (IllegalArgumentException e) {
            throw rejected("an action is not known");
        }
        List<AllowedOutcome> candidates = allowed.stream().filter(o -> o.action() == action).toList();
        if (candidates.isEmpty()) {
            throw rejected("an action is not among the allowed outcomes");
        }

        Map<String, String> provided = aiParams(node.get("params"), action);
        AllowedOutcome outcome = select(candidates, provided.get(SELECTOR));
        double confidence = confidence(node.get("confidence"));
        String rationale = rationale(node.get("rationale"));

        Map<String, Object> params = new LinkedHashMap<>(outcome.params());
        boolean wroteText = false;
        for (Map.Entry<String, String> entry : provided.entrySet()) {
            if (!SELECTOR.equals(entry.getKey())) {
                params.put(entry.getKey(), entry.getValue());
                wroteText = true;
            }
        }
        if (wroteText) {
            params.put(AI_GENERATED, Boolean.TRUE);
        }
        return new AiDecision(action, params, rationale, confidence);
    }

    /** Only the free-text fields of the action and, to tell apart status outcomes, the target status. */
    private Map<String, String> aiParams(JsonNode params, ActionType action) {
        Map<String, String> result = new HashMap<>();
        if (params == null || params.isNull()) {
            return result;
        }
        if (!params.isObject()) {
            throw rejected("params is not an object");
        }
        Map<String, Integer> limits = TEXT_FIELDS.get(action);
        for (Iterator<Map.Entry<String, JsonNode>> fields = params.fields(); fields.hasNext(); ) {
            Map.Entry<String, JsonNode> field = fields.next();
            boolean selector = SELECTOR.equals(field.getKey())
                    && (action == ActionType.CHANGE_ASSESSMENT_STATUS || action == ActionType.CHANGE_TASK_STATUS);
            Integer limit = selector ? Integer.valueOf(32) : limits.get(field.getKey());
            if (limit == null) {
                throw rejected("a decision sets a parameter that the AI may not set");
            }
            if (!field.getValue().isTextual() || field.getValue().asText().length() > limit) {
                throw rejected("a parameter has the wrong type or is too long");
            }
            result.put(field.getKey(), field.getValue().asText());
        }
        return result;
    }

    private AllowedOutcome select(List<AllowedOutcome> candidates, String chosenStatus) {
        if (candidates.size() == 1) {
            AllowedOutcome only = candidates.get(0);
            if (chosenStatus != null && !chosenStatus.equals(only.params().get(SELECTOR))) {
                throw rejected("the chosen status is not an allowed outcome");
            }
            return only;
        }
        List<AllowedOutcome> matching = candidates.stream().filter(o -> chosenStatus != null && chosenStatus.equals(o.params().get(SELECTOR))).toList();
        if (matching.size() != 1) {
            throw rejected("the chosen outcome is ambiguous or not allowed");
        }
        return matching.get(0);
    }

    private static double confidence(JsonNode node) {
        if (node == null || !node.isNumber()) {
            throw rejected("a decision has no numeric confidence");
        }
        double value = node.asDouble();
        if (Double.isNaN(value) || value < 0.0 || value > 1.0) {
            throw rejected("a confidence is outside 0 to 1");
        }
        return value;
    }

    private static String rationale(JsonNode node) {
        if (node == null || node.isNull()) {
            return "";
        }
        if (!node.isTextual()) {
            throw rejected("a rationale is not text");
        }
        String text = node.asText().trim();
        return text.length() > MAX_RATIONALE ? text.substring(0, MAX_RATIONALE) : text;
    }

    private JsonNode readRoot(String response) {
        if (response == null || response.isBlank()) {
            throw rejected("the answer is empty");
        }
        String text = response.trim();
        if (text.startsWith("```")) {
            text = text.replaceFirst("^```[a-zA-Z]*\\s*", "").replaceFirst("\\s*```\\s*$", "");
        }
        try {
            return mapper.readTree(text);
        } catch (Exception e) {
            throw rejected("the answer is not valid JSON");
        }
    }

    private static ProcessActionException rejected(String reason) {
        return new ProcessActionException("The AI answer was rejected: " + reason);
    }
}
