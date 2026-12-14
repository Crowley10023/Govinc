package com.govinc.process.definition.graph;

import com.govinc.assessment.AssessmentStatus;
import com.govinc.governance.TaskStatus;
import com.govinc.process.definition.ProcessType;
import com.govinc.process.entity.ContextPaths;
import com.govinc.process.entity.EntityRef;
import com.govinc.process.entity.EntityType;
import com.govinc.process.entity.ReferenceChecker;
import org.springframework.stereotype.Component;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Validation before activation (CR-006 S7): one trigger, all nodes reachable, no cycles, well-formed node settings,
 * parsable templates, and - when a {@link ReferenceChecker} is given - existing references that belong to the assigned
 * catalogs. Findings carry i18n keys ({@code process.validation.*}); an empty list means the graph is valid.
 */
@Component
public class ProcessGraphValidator {

    public static final int MAX_RECIPIENTS = 50;
    public static final Set<String> AI_CONTEXT_PARTS = Set.of("ASSESSMENT", "CONTROL_ANSWERS", "COMMENTS", "TASK");

    private static final Pattern NODE_ID = Pattern.compile("[A-Za-z0-9_-]{1,64}");
    private static final Set<EntityType> PEOPLE = EnumSet.of(EntityType.USER, EntityType.ROLE);

    public List<ValidationIssue> validate(ProcessGraph graph, ProcessType type, Set<Long> catalogIds, ReferenceChecker refs) {
        List<ValidationIssue> issues = new ArrayList<>();
        Set<Long> catalogs = catalogIds == null ? Set.of() : catalogIds;
        if (type == ProcessType.SECURITY_CATALOG && catalogs.isEmpty()) {
            issues.add(ValidationIssue.of("process.validation.catalogRequired", null));
        }
        if (type == ProcessType.GENERAL && !catalogs.isEmpty()) {
            issues.add(ValidationIssue.of("process.validation.catalogNotAllowed", null));
        }
        if (graph.nodes().isEmpty()) {
            issues.add(ValidationIssue.of("process.validation.empty", null));
            return issues;
        }

        Map<String, GraphNode> byId = new HashMap<>();
        for (GraphNode node : graph.nodes()) {
            if (node.id() == null || !NODE_ID.matcher(node.id()).matches()) {
                issues.add(ValidationIssue.of("process.validation.nodeId", node.id()));
                continue;
            }
            if (byId.put(node.id(), node) != null) {
                issues.add(ValidationIssue.of("process.validation.duplicateNode", node.id()));
            }
            if (node.kind() == null) {
                issues.add(ValidationIssue.of("process.validation.nodeKind", node.id()));
            }
        }

        List<GraphEdge> validEdges = validateEdges(graph, byId, issues);
        validateStructure(graph, byId, validEdges, issues);

        Context context = new Context(type, catalogs, refs);
        for (GraphNode node : graph.nodes()) {
            if (node.kind() == null || node.id() == null) {
                continue;
            }
            switch (node.kind()) {
                case TRIGGER -> validateTrigger(node, issues);
                case CONDITION -> validateCondition(node, issues, context);
                case ACTION -> validateActionNode(node, issues, context);
                case AI_DECISION -> validateAiNode(node, issues, context);
                case APPROVAL -> checkRef(issues, node.id(), "approver", node.text("approver"), PEOPLE, false, context);
                case END -> { }
            }
        }
        return issues;
    }

    private record Context(ProcessType type, Set<Long> catalogIds, ReferenceChecker refs) { }

    // ---------------------------------------------------------------- edges and structure

    private List<GraphEdge> validateEdges(ProcessGraph graph, Map<String, GraphNode> byId, List<ValidationIssue> issues) {
        List<GraphEdge> valid = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (GraphEdge edge : graph.edges()) {
            String label = (edge.from() + "->" + edge.to());
            if (!byId.containsKey(edge.from()) || !byId.containsKey(edge.to())) {
                issues.add(ValidationIssue.of("process.validation.edgeUnknownNode", null, label));
                continue;
            }
            if (edge.from().equals(edge.to())) {
                issues.add(ValidationIssue.of("process.validation.edgeSelfLoop", edge.from()));
                continue;
            }
            if (!seen.add(edge.from() + "|" + edge.to() + "|" + edge.branch())) {
                issues.add(ValidationIssue.of("process.validation.edgeDuplicate", edge.from(), label));
                continue;
            }
            valid.add(edge);
        }
        return valid;
    }

    private void validateStructure(ProcessGraph graph, Map<String, GraphNode> byId, List<GraphEdge> edges,
                                   List<ValidationIssue> issues) {
        List<GraphNode> triggers = graph.nodesOfKind(NodeKind.TRIGGER);
        if (triggers.size() != 1) {
            issues.add(ValidationIssue.of("process.validation.triggerCount", null, String.valueOf(triggers.size())));
        }

        Map<String, List<GraphEdge>> outgoing = new HashMap<>();
        for (GraphEdge edge : edges) {
            outgoing.computeIfAbsent(edge.from(), k -> new ArrayList<>()).add(edge);
        }
        for (GraphNode node : byId.values()) {
            if (node.kind() == null) {
                continue;
            }
            List<GraphEdge> out = outgoing.getOrDefault(node.id(), List.of());
            switch (node.kind()) {
                case TRIGGER -> {
                    if (out.size() != 1) {
                        issues.add(ValidationIssue.of("process.validation.triggerOutgoing", node.id()));
                    }
                }
                case ACTION, APPROVAL -> {
                    if (out.size() > 1) {
                        issues.add(ValidationIssue.of("process.validation.singleOutgoing", node.id()));
                    }
                }
                case END -> {
                    if (!out.isEmpty()) {
                        issues.add(ValidationIssue.of("process.validation.endOutgoing", node.id()));
                    }
                }
                case CONDITION -> {
                    long yes = out.stream().filter(e -> "true".equals(e.branch())).count();
                    long no = out.stream().filter(e -> "false".equals(e.branch())).count();
                    if (out.size() != 2 || yes != 1 || no != 1) {
                        issues.add(ValidationIssue.of("process.validation.conditionBranches", node.id()));
                    }
                }
                case AI_DECISION -> {
                    if (out.size() > 1) {
                        issues.add(ValidationIssue.of("process.validation.singleOutgoing", node.id()));
                    }
                }
            }
        }

        if (triggers.size() == 1) {
            Set<String> reachable = new HashSet<>();
            Deque<String> queue = new ArrayDeque<>();
            queue.add(triggers.get(0).id());
            reachable.add(triggers.get(0).id());
            while (!queue.isEmpty()) {
                for (GraphEdge edge : outgoing.getOrDefault(queue.poll(), List.of())) {
                    if (reachable.add(edge.to())) {
                        queue.add(edge.to());
                    }
                }
            }
            for (GraphNode node : graph.nodes()) {
                if (node.id() != null && byId.containsKey(node.id()) && !reachable.contains(node.id())) {
                    issues.add(ValidationIssue.of("process.validation.unreachable", node.id()));
                }
            }
        }
        if (hasCycle(byId.keySet(), outgoing)) {
            issues.add(ValidationIssue.of("process.validation.cycle", null));
        }
    }

    private static boolean hasCycle(Set<String> ids, Map<String, List<GraphEdge>> outgoing) {
        Map<String, Integer> state = new HashMap<>();
        for (String id : ids) {
            if (state.getOrDefault(id, 0) == 0 && dfsCycle(id, outgoing, state)) {
                return true;
            }
        }
        return false;
    }

    private static boolean dfsCycle(String start, Map<String, List<GraphEdge>> outgoing, Map<String, Integer> state) {
        // iterative DFS (0 = new, 1 = on the current path, 2 = done): graphs are bounded but stay stack-safe
        Deque<String> stack = new ArrayDeque<>();
        Deque<Integer> nextChild = new ArrayDeque<>();
        stack.push(start);
        nextChild.push(0);
        state.put(start, 1);
        while (!stack.isEmpty()) {
            String node = stack.peek();
            int index = nextChild.pop();
            List<GraphEdge> out = outgoing.getOrDefault(node, List.of());
            if (index < out.size()) {
                nextChild.push(index + 1);
                String target = out.get(index).to();
                int targetState = state.getOrDefault(target, 0);
                if (targetState == 1) {
                    return true;
                }
                if (targetState == 0) {
                    state.put(target, 1);
                    stack.push(target);
                    nextChild.push(0);
                }
            } else {
                state.put(node, 2);
                stack.pop();
            }
        }
        return false;
    }

    // ---------------------------------------------------------------- trigger and condition

    private void validateTrigger(GraphNode node, List<ValidationIssue> issues) {
        TriggerEvent event = enumValue(TriggerEvent.class, node.text("event"));
        if (event == null) {
            issues.add(ValidationIssue.of("process.validation.triggerEvent", node.id()));
            return;
        }
        if (!event.isSelectable()) {
            issues.add(ValidationIssue.of("process.validation.triggerUnsupported", node.id()));
            return;
        }
        List<String> from = node.textList("from");
        List<String> to = node.textList("to");
        boolean statusEvent = event == TriggerEvent.ASSESSMENT_STATUS_CHANGED || event == TriggerEvent.GOVERNANCE_TASK_STATUS_CHANGED;
        if (!statusEvent) {
            if (!from.isEmpty() || !to.isEmpty()) {
                issues.add(ValidationIssue.of("process.validation.triggerStatusNotAllowed", node.id()));
            }
            return;
        }
        Class<? extends Enum> statusType = event == TriggerEvent.ASSESSMENT_STATUS_CHANGED ? AssessmentStatus.class : TaskStatus.class;
        for (String status : concat(from, to)) {
            if (enumValue(statusType, status) == null) {
                issues.add(ValidationIssue.of("process.validation.triggerStatus", node.id(), status));
            }
        }
    }

    private void validateCondition(GraphNode node, List<ValidationIssue> issues, Context context) {
        String combinator = node.text("combinator");
        if (combinator != null && !combinator.equals("AND") && !combinator.equals("OR")) {
            issues.add(ValidationIssue.of("process.validation.conditionCombinator", node.id(), combinator));
        }
        Object rules = node.config().get("rules");
        if (!(rules instanceof List<?> list) || list.isEmpty() || list.size() > 20) {
            issues.add(ValidationIssue.of("process.validation.conditionRules", node.id()));
            return;
        }
        for (Object entry : list) {
            if (!(entry instanceof Map<?, ?> rule)) {
                issues.add(ValidationIssue.of("process.validation.conditionRule", node.id()));
                continue;
            }
            ConditionField field = ConditionField.byPath(asString(rule.get("field"))).orElse(null);
            ConditionOperator operator = enumValue(ConditionOperator.class, asString(rule.get("operator")));
            if (field == null || operator == null || !field.operators().contains(operator)) {
                issues.add(ValidationIssue.of("process.validation.conditionRule", node.id()));
                continue;
            }
            Object value = rule.get("value");
            List<String> values = new ArrayList<>();
            if (operator.isList()) {
                if (value instanceof List<?> items && !items.isEmpty()) {
                    items.forEach(item -> values.add(valueText(item)));
                } else {
                    issues.add(ValidationIssue.of("process.validation.conditionValue", node.id(), field.path()));
                    continue;
                }
            } else {
                values.add(valueText(value));
            }
            for (String text : values) {
                if (!field.acceptsValue(text)) {
                    issues.add(ValidationIssue.of("process.validation.conditionValue", node.id(), field.path()));
                } else if (field.kind() == ConditionField.Kind.ENTITY) {
                    checkRef(issues, node.id(), field.path(), text, EnumSet.allOf(EntityType.class), false, context);
                }
            }
        }
    }

    // ---------------------------------------------------------------- actions and AI decisions

    private void validateActionNode(GraphNode node, List<ValidationIssue> issues, Context context) {
        ExecutionMode mode = validateMode(node, issues, context);
        ActionType action = enumValue(ActionType.class, node.text("action"));
        if (action == null) {
            issues.add(ValidationIssue.of("process.validation.actionType", node.id()));
            return;
        }
        validateActionParams(node.id(), action, asMap(node.config().get("params")), mode, issues, context);
    }

    private void validateAiNode(GraphNode node, List<ValidationIssue> issues, Context context) {
        ExecutionMode mode = validateMode(node, issues, context);
        String instruction = node.text("instruction");
        if (instruction == null || instruction.isBlank() || instruction.length() > 4000) {
            issues.add(ValidationIssue.of("process.validation.aiInstruction", node.id()));
        }
        List<String> parts = node.textList("contextSelection");
        if (parts.isEmpty() || !AI_CONTEXT_PARTS.containsAll(parts)) {
            issues.add(ValidationIssue.of("process.validation.aiContext", node.id()));
        }
        Object outcomes = node.config().get("allowedOutcomes");
        if (!(outcomes instanceof List<?> list) || list.isEmpty() || list.size() > 20) {
            issues.add(ValidationIssue.of("process.validation.aiOutcomes", node.id()));
            return;
        }
        for (Object entry : list) {
            Map<String, Object> outcome = asMap(entry);
            ActionType action = enumValue(ActionType.class, asString(outcome.get("action")));
            if (action == null) {
                issues.add(ValidationIssue.of("process.validation.aiOutcome", node.id(), String.valueOf(outcome.get("action"))));
                continue;
            }
            validateActionParams(node.id(), action, asMap(outcome.get("params")), mode, issues, context);
        }
    }

    private ExecutionMode validateMode(GraphNode node, List<ValidationIssue> issues, Context context) {
        ExecutionMode mode = enumValue(ExecutionMode.class, node.text("mode"));
        if (mode == null) {
            issues.add(ValidationIssue.of("process.validation.mode", node.id()));
        }
        String approver = node.text("approver");
        if (approver != null && !approver.isBlank()) {
            checkRef(issues, node.id(), "approver", approver, PEOPLE, false, context);
        }
        return mode;
    }

    private void validateActionParams(String nodeId, ActionType action, Map<String, Object> params, ExecutionMode mode,
                                      List<ValidationIssue> issues, Context context) {
        switch (action) {
            case SEND_EMAIL -> {
                Object recipients = params.get("recipients");
                if (!(recipients instanceof List<?> list) || list.isEmpty() || list.size() > MAX_RECIPIENTS) {
                    issues.add(ValidationIssue.of("process.validation.recipients", nodeId, String.valueOf(MAX_RECIPIENTS)));
                } else {
                    for (Object recipient : list) {
                        checkRef(issues, nodeId, "recipients", asString(recipient), PEOPLE, true, context);
                    }
                }
                template(issues, nodeId, "subject", asString(params.get("subject")), 200, true);
                template(issues, nodeId, "body", asString(params.get("body")), 10_000, true);
                textKey(issues, nodeId, "subjectKey", params.get("subjectKey"));
                textKey(issues, nodeId, "bodyKey", params.get("bodyKey"));
            }
            case CREATE_TASK -> {
                template(issues, nodeId, "title", asString(params.get("title")), 255, true);
                template(issues, nodeId, "description", asString(params.get("description")), 5000, false);
                optionalRef(issues, nodeId, "assignee", params.get("assignee"), Set.of(EntityType.USER), context);
                optionalRef(issues, nodeId, "createdBy", params.get("createdBy"), Set.of(EntityType.USER), context);
                textKey(issues, nodeId, "titleKey", params.get("titleKey"));
                textKey(issues, nodeId, "descriptionKey", params.get("descriptionKey"));
                optionalRef(issues, nodeId, "catalog", params.get("catalog"), Set.of(EntityType.SECURITY_CATALOG), context);
                optionalRef(issues, nodeId, "control", params.get("control"), Set.of(EntityType.SECURITY_CONTROL), context);
                optionalRef(issues, nodeId, "domain", params.get("domain"), Set.of(EntityType.SECURITY_CONTROL_DOMAIN), context);
                optionalRef(issues, nodeId, "assessment", params.get("assessment"), Set.of(EntityType.ASSESSMENT), context);
                optionalRef(issues, nodeId, "project", params.get("project"), Set.of(EntityType.GOVERNANCE_PROJECT), context);
                Object due = params.get("dueInDays");
                if (due != null && !(due instanceof Integer days && days >= 0 && days <= 365)) {
                    issues.add(ValidationIssue.of("process.validation.dueInDays", nodeId));
                }
            }
            case CHANGE_ASSESSMENT_STATUS -> {
                AssessmentStatus target = enumValue(AssessmentStatus.class, asString(params.get("targetStatus")));
                if (target == null) {
                    issues.add(ValidationIssue.of("process.validation.targetStatus", nodeId));
                } else if (target == AssessmentStatus.CLOSED && mode != ExecutionMode.APPROVAL_REQUIRED) {
                    issues.add(ValidationIssue.of("process.validation.closedNeedsApproval", nodeId));
                }
                optionalRef(issues, nodeId, "assessment", params.get("assessment"), Set.of(EntityType.ASSESSMENT), context);
            }
            case CHANGE_TASK_STATUS -> {
                if (enumValue(TaskStatus.class, asString(params.get("targetStatus"))) == null) {
                    issues.add(ValidationIssue.of("process.validation.targetStatus", nodeId));
                }
                checkRef(issues, nodeId, "task", asString(params.get("task")), Set.of(EntityType.GOVERNANCE_TASK), false, context);
            }
        }
    }

    /** A localised text key is optional; when present it must be a {@code process.text.*} message key. */
    private void textKey(List<ValidationIssue> issues, String nodeId, String field, Object value) {
        if (value == null || (value instanceof String s && s.isBlank())) {
            return;
        }
        if (!(value instanceof String key) || !key.matches("process\\.text\\.[A-Za-z0-9_.]{1,80}")) {
            issues.add(ValidationIssue.of("process.validation.textKey", nodeId, field));
        }
    }

    private void template(List<ValidationIssue> issues, String nodeId, String field, String value, int maxLength, boolean required) {
        if (value == null || value.isBlank()) {
            if (required) {
                issues.add(ValidationIssue.of("process.validation.templateRequired", nodeId, field));
            }
            return;
        }
        if (value.length() > maxLength) {
            issues.add(ValidationIssue.of("process.validation.templateTooLong", nodeId, field, String.valueOf(maxLength)));
            return;
        }
        TemplateSyntax.Result result = TemplateSyntax.parse(value);
        if (!result.ok()) {
            issues.add(ValidationIssue.of("process.validation.templateSyntax", nodeId, field, result.error().orElse("")));
        }
    }

    private void optionalRef(List<ValidationIssue> issues, String nodeId, String field, Object value,
                             Set<EntityType> allowed, Context context) {
        if (value != null && !(value instanceof String s && s.isBlank())) {
            checkRef(issues, nodeId, field, asString(value), allowed, false, context);
        }
    }

    /** A reference is a literal {@code TYPE:id} / {@code ROLE:name} or a context path; see {@link ContextPaths}. */
    private void checkRef(List<ValidationIssue> issues, String nodeId, String field, String value,
                          Set<EntityType> allowed, boolean allowEmailPath, Context context) {
        if (value == null || value.isBlank()) {
            issues.add(ValidationIssue.of("process.validation.referenceRequired", nodeId, field));
            return;
        }
        EntityRef ref = EntityRef.parse(value).orElse(null);
        if (ref != null) {
            if (!allowed.contains(ref.type())) {
                issues.add(ValidationIssue.of("process.validation.referenceType", nodeId, field, value));
            } else if (context.refs() != null) {
                if (!context.refs().exists(ref)) {
                    issues.add(ValidationIssue.of("process.validation.referenceMissing", nodeId, field, value));
                } else if (context.type() == ProcessType.SECURITY_CATALOG
                        && !context.refs().belongsToCatalogs(ref, context.catalogIds())) {
                    issues.add(ValidationIssue.of("process.validation.referenceCatalog", nodeId, field, value));
                }
            }
            return;
        }
        if (ContextPaths.isEmailPath(value)) {
            if (!allowEmailPath) {
                issues.add(ValidationIssue.of("process.validation.referenceType", nodeId, field, value));
            }
            return;
        }
        EntityType pathType = ContextPaths.typeOf(value).orElse(null);
        if (pathType == null) {
            issues.add(ValidationIssue.of("process.validation.referenceInvalid", nodeId, field, value));
        } else if (!allowed.contains(pathType)) {
            issues.add(ValidationIssue.of("process.validation.referenceType", nodeId, field, value));
        }
    }

    // ---------------------------------------------------------------- helpers

    @SuppressWarnings({"unchecked", "rawtypes"})
    private static <E extends Enum> E enumValue(Class<E> type, String name) {
        if (name == null) {
            return null;
        }
        try {
            return (E) Enum.valueOf(type, name);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> asMap(Object value) {
        return value instanceof Map<?, ?> map ? (Map<String, Object>) map : Map.of();
    }

    private static String asString(Object value) {
        return value instanceof String s ? s : null;
    }

    private static String valueText(Object value) {
        return value == null ? null : String.valueOf(value);
    }

    private static List<String> concat(List<String> a, List<String> b) {
        List<String> all = new ArrayList<>(a);
        all.addAll(b);
        return all;
    }
}
