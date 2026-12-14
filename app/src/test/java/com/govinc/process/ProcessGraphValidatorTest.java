package com.govinc.process;

import com.govinc.process.definition.ProcessType;
import com.govinc.process.definition.graph.GraphFormatException;
import com.govinc.process.definition.graph.ProcessGraph;
import com.govinc.process.definition.graph.ProcessGraphCodec;
import com.govinc.process.definition.graph.ProcessGraphValidator;
import com.govinc.process.definition.graph.TemplateSyntax;
import com.govinc.process.definition.graph.ValidationIssue;
import com.govinc.process.entity.EntityRef;
import com.govinc.process.entity.ReferenceChecker;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** CR-006 PE-21: graph (de)serialisation limits and every validation rule (S7). */
class ProcessGraphValidatorTest {

    private final ProcessGraphCodec codec = new ProcessGraphCodec();
    private final ProcessGraphValidator validator = new ProcessGraphValidator();

    // ---------------------------------------------------------------- graph building

    private static String node(String id, String kind, String config) {
        return "{\"id\":\"" + id + "\",\"kind\":\"" + kind + "\",\"label\":\"" + id + "\",\"x\":0,\"y\":0,\"config\":" + config + "}";
    }

    private static String edge(String from, String to, String branch) {
        return "{\"id\":\"" + from + "-" + to + "\",\"from\":\"" + from + "\",\"to\":\"" + to + "\","
                + (branch == null ? "\"branch\":null" : "\"branch\":\"" + branch + "\"") + "}";
    }

    private static String json(List<String> nodes, List<String> edges) {
        return "{\"schemaVersion\":1,\"nodes\":[" + String.join(",", nodes) + "],\"edges\":[" + String.join(",", edges) + "]}";
    }

    private static final String TRIGGER = node("t1", "TRIGGER", "{\"event\":\"ASSESSMENT_STATUS_CHANGED\",\"from\":[],\"to\":[\"REVIEW\"]}");
    private static final String CONDITION = node("c1", "CONDITION",
            "{\"combinator\":\"AND\",\"rules\":[{\"field\":\"assessment.answeredRatio\",\"operator\":\"LT\",\"value\":0.8}]}");
    private static final String AI = node("ai1", "AI_DECISION", "{\"instruction\":\"Review the answers\",\"mode\":\"APPROVAL_REQUIRED\","
            + "\"contextSelection\":[\"CONTROL_ANSWERS\",\"COMMENTS\"],\"allowedOutcomes\":["
            + "{\"action\":\"CREATE_TASK\",\"params\":{\"title\":\"Rework {assessment.name}\",\"assignee\":\"trigger.assessment.createdBy\"}},"
            + "{\"action\":\"CHANGE_ASSESSMENT_STATUS\",\"params\":{\"targetStatus\":\"OPEN\"}},"
            + "{\"action\":\"SEND_EMAIL\",\"params\":{\"recipients\":[\"trigger.assessment.interviewees\"],"
            + "\"subject\":\"Information\",\"body\":\"Please complete {assessment.name}: {assessment.link}\"}}]}");
    private static final String APPROVAL = node("ap1", "APPROVAL", "{\"approver\":\"ROLE:INFORMATION_SECURITY_MANAGER\"}");
    private static final String ACTION = node("a1", "ACTION",
            "{\"action\":\"CREATE_TASK\",\"mode\":\"APPROVAL_REQUIRED\",\"params\":{\"title\":\"Follow up\"}}");
    private static final String END = node("e1", "END", "{}");

    private List<String> nodes(String... nodes) {
        return new ArrayList<>(List.of(nodes));
    }

    private List<String> baseNodes() {
        return nodes(TRIGGER, CONDITION, AI, APPROVAL, ACTION, END);
    }

    private List<String> baseEdges() {
        return new ArrayList<>(List.of(edge("t1", "c1", null), edge("c1", "ai1", "true"), edge("c1", "e1", "false"),
                edge("ai1", "ap1", null), edge("ap1", "a1", null), edge("a1", "e1", null)));
    }

    private List<ValidationIssue> validate(List<String> nodes, List<String> edges) {
        return validate(nodes, edges, ProcessType.GENERAL, Set.of(), null);
    }

    private List<ValidationIssue> validate(List<String> nodes, List<String> edges, ProcessType type, Set<Long> catalogs,
                                           ReferenceChecker refs) {
        ProcessGraph graph = codec.parse(json(nodes, edges));
        return validator.validate(graph, type, catalogs, refs);
    }

    private static List<String> keys(List<ValidationIssue> issues) {
        return issues.stream().map(ValidationIssue::messageKey).distinct().toList();
    }

    private static void assertOnly(List<ValidationIssue> issues, String key) {
        assertThat(keys(issues)).containsExactly("process.validation." + key);
    }

    private List<String> replace(List<String> nodes, String id, String replacement) {
        List<String> result = new ArrayList<>();
        for (String n : nodes) {
            result.add(n.contains("\"id\":\"" + id + "\"") ? replacement : n);
        }
        return result;
    }

    // ---------------------------------------------------------------- the example process

    @Test
    void theExampleProcessIsValid() {
        assertThat(validate(baseNodes(), baseEdges())).isEmpty();
    }

    @Test
    void roundTripKeepsTheGraph() {
        ProcessGraph graph = codec.parse(json(baseNodes(), baseEdges()));
        assertThat(codec.parse(codec.toJson(graph))).isEqualTo(graph);
    }

    // ---------------------------------------------------------------- structure

    @Test
    void emptyGraphIsInvalid() {
        assertOnly(validate(nodes(), new ArrayList<>()), "empty");
    }

    @Test
    void exactlyOneTriggerIsRequired() {
        List<String> noTrigger = baseNodes();
        noTrigger.remove(TRIGGER);
        List<String> edges = baseEdges();
        edges.removeIf(e -> e.contains("\"from\":\"t1\""));
        assertThat(keys(validate(noTrigger, edges))).contains("process.validation.triggerCount");

        List<String> two = baseNodes();
        two.add(node("t2", "TRIGGER", "{\"event\":\"MANUAL\"}"));
        assertThat(keys(validate(two, baseEdges()))).contains("process.validation.triggerCount");
    }

    @Test
    void unreachableNodesAreReported() {
        List<String> nodes = baseNodes();
        nodes.add(node("a2", "ACTION", "{\"action\":\"CREATE_TASK\",\"mode\":\"APPROVAL_REQUIRED\",\"params\":{\"title\":\"x\"}}"));
        List<ValidationIssue> issues = validate(nodes, baseEdges());
        assertOnly(issues, "unreachable");
        assertThat(issues.get(0).nodeId()).isEqualTo("a2");
    }

    @Test
    void cyclesAreRejected() {
        List<String> edges = baseEdges();
        edges.removeIf(e -> e.contains("\"from\":\"a1\""));
        edges.add(edge("a1", "ai1", null));
        assertThat(keys(validate(baseNodes(), edges))).contains("process.validation.cycle");
    }

    @Test
    void duplicateIdsAndBrokenEdgesAreRejected() {
        List<String> nodes = baseNodes();
        nodes.add(END);
        assertThat(keys(validate(nodes, baseEdges()))).contains("process.validation.duplicateNode");

        List<String> edges = baseEdges();
        edges.add(edge("a1", "missing", null));
        assertThat(keys(validate(baseNodes(), edges))).contains("process.validation.edgeUnknownNode");

        edges = baseEdges();
        edges.add(edge("ai1", "ai1", null));
        assertThat(keys(validate(baseNodes(), edges))).contains("process.validation.edgeSelfLoop");

        edges = baseEdges();
        edges.add(edge("ai1", "ap1", null));
        assertThat(keys(validate(baseNodes(), edges))).contains("process.validation.edgeDuplicate");

        assertThat(keys(validate(replace(baseNodes(), "e1", node("bad id!", "END", "{}")), baseEdges())))
                .contains("process.validation.nodeId");
    }

    @Test
    void outgoingConnectionRules() {
        List<String> edges = baseEdges();
        edges.removeIf(e -> e.contains("\"to\":\"e1\"") && e.contains("\"from\":\"c1\""));
        assertThat(keys(validate(baseNodes(), edges))).contains("process.validation.conditionBranches");

        edges = baseEdges();
        edges.removeIf(e -> e.contains("\"from\":\"c1\""));
        edges.add(edge("c1", "ai1", "true"));
        edges.add(edge("c1", "e1", "true"));
        assertThat(keys(validate(baseNodes(), edges))).contains("process.validation.conditionBranches");

        edges = baseEdges();
        edges.add(edge("a1", "ap1", null));
        assertThat(keys(validate(baseNodes(), edges))).contains("process.validation.singleOutgoing");

        edges = baseEdges();
        edges.add(edge("e1", "a1", null));
        assertThat(keys(validate(baseNodes(), edges))).contains("process.validation.endOutgoing");

        edges = baseEdges();
        edges.add(edge("t1", "e1", null));
        assertThat(keys(validate(baseNodes(), edges))).contains("process.validation.triggerOutgoing");
    }

    // ---------------------------------------------------------------- trigger and condition

    @Test
    void triggerEventAndStatusSelections() {
        assertOnly(validate(replace(baseNodes(), "t1", node("t1", "TRIGGER", "{\"event\":\"NOPE\"}")), baseEdges()), "triggerEvent");
        assertOnly(validate(replace(baseNodes(), "t1", node("t1", "TRIGGER",
                "{\"event\":\"ASSESSMENT_STATUS_CHANGED\",\"to\":[\"DONE\"]}")), baseEdges()), "triggerStatus");
        assertOnly(validate(replace(baseNodes(), "t1", node("t1", "TRIGGER",
                "{\"event\":\"ASSESSMENT_CREATED\",\"to\":[\"OPEN\"]}")), baseEdges()), "triggerStatusNotAllowed");
        // CR-007 C7-13: the removed MANUAL trigger is reported as no longer supported (it was the event of the check above before)
        assertOnly(validate(replace(baseNodes(), "t1", node("t1", "TRIGGER", "{\"event\":\"MANUAL\"}")), baseEdges()), "triggerUnsupported");
        // task statuses are valid for the task event, assessment statuses are not
        assertThat(validate(replace(baseNodes(), "t1", node("t1", "TRIGGER",
                "{\"event\":\"GOVERNANCE_TASK_STATUS_CHANGED\",\"from\":[\"IN_PROGRESS\"],\"to\":[\"DONE\"]}")), baseEdges())).isEmpty();
        assertOnly(validate(replace(baseNodes(), "t1", node("t1", "TRIGGER",
                "{\"event\":\"GOVERNANCE_TASK_STATUS_CHANGED\",\"to\":[\"REVIEW\"]}")), baseEdges()), "triggerStatus");
    }

    @Test
    void conditionRulesAreChecked() {
        assertOnly(validate(replace(baseNodes(), "c1", node("c1", "CONDITION", "{\"rules\":[]}")), baseEdges()), "conditionRules");
        assertOnly(validate(replace(baseNodes(), "c1", node("c1", "CONDITION",
                "{\"combinator\":\"XOR\",\"rules\":[{\"field\":\"assessment.status\",\"operator\":\"EQ\",\"value\":\"OPEN\"}]}")), baseEdges()),
                "conditionCombinator");
        // unknown field, operator that does not fit (LT on a status), bad values
        for (String rule : List.of(
                "{\"field\":\"assessment.secret\",\"operator\":\"EQ\",\"value\":\"1\"}",
                "{\"field\":\"assessment.status\",\"operator\":\"LT\",\"value\":\"OPEN\"}",
                "\"not an object\"")) {
            assertOnly(validate(replace(baseNodes(), "c1", node("c1", "CONDITION", "{\"rules\":[" + rule + "]}")), baseEdges()),
                    "conditionRule");
        }
        for (String rule : List.of(
                "{\"field\":\"assessment.status\",\"operator\":\"EQ\",\"value\":\"NOPE\"}",
                "{\"field\":\"assessment.answeredRatio\",\"operator\":\"GT\",\"value\":\"abc\"}",
                "{\"field\":\"assessment.status\",\"operator\":\"IN\",\"value\":\"OPEN\"}",
                "{\"field\":\"assessment.catalog\",\"operator\":\"EQ\",\"value\":\"not-a-ref\"}")) {
            assertOnly(validate(replace(baseNodes(), "c1", node("c1", "CONDITION", "{\"rules\":[" + rule + "]}")), baseEdges()),
                    "conditionValue");
        }
        assertThat(validate(replace(baseNodes(), "c1", node("c1", "CONDITION",
                "{\"combinator\":\"OR\",\"rules\":[{\"field\":\"assessment.status\",\"operator\":\"IN\",\"value\":[\"OPEN\",\"REVIEW\"]},"
                        + "{\"field\":\"task.dueInDays\",\"operator\":\"GE\",\"value\":3}]}")), baseEdges())).isEmpty();
    }

    // ---------------------------------------------------------------- actions

    private List<ValidationIssue> withAction(String config) {
        return validate(replace(baseNodes(), "a1", node("a1", "ACTION", config)), baseEdges());
    }

    @Test
    void actionTypeModeAndApprover() {
        assertOnly(withAction("{\"action\":\"DELETE_EVERYTHING\",\"mode\":\"AUTOMATIC\",\"params\":{}}"), "actionType");
        assertOnly(withAction("{\"action\":\"CREATE_TASK\",\"params\":{\"title\":\"x\"}}"), "mode");
        assertOnly(withAction("{\"action\":\"CREATE_TASK\",\"mode\":\"AUTOMATIC\",\"approver\":\"ASSESSMENT:5\",\"params\":{\"title\":\"x\"}}"),
                "referenceType");
        assertThat(withAction("{\"action\":\"CREATE_TASK\",\"mode\":\"AUTOMATIC\",\"approver\":\"USER:5\",\"params\":{\"title\":\"x\"}}")).isEmpty();
    }

    @Test
    void sendEmailParameters() {
        assertOnly(withAction("{\"action\":\"SEND_EMAIL\",\"mode\":\"AUTOMATIC\",\"params\":{\"recipients\":[],\"subject\":\"s\",\"body\":\"b\"}}"),
                "recipients");
        assertOnly(withAction("{\"action\":\"SEND_EMAIL\",\"mode\":\"AUTOMATIC\",\"params\":{\"recipients\":[\"someone@example.com\"],"
                + "\"subject\":\"s\",\"body\":\"b\"}}"), "referenceInvalid");
        assertOnly(withAction("{\"action\":\"SEND_EMAIL\",\"mode\":\"AUTOMATIC\",\"params\":{\"recipients\":[\"ASSESSMENT:5\"],"
                + "\"subject\":\"s\",\"body\":\"b\"}}"), "referenceType");
        assertOnly(withAction("{\"action\":\"SEND_EMAIL\",\"mode\":\"AUTOMATIC\",\"params\":{\"recipients\":[\"USER:1\"],\"body\":\"b\"}}"),
                "templateRequired");
        // an e-mail path is a valid recipient, an entity path that is not a person is not
        assertThat(withAction("{\"action\":\"SEND_EMAIL\",\"mode\":\"AUTOMATIC\",\"params\":{\"recipients\":"
                + "[\"trigger.assessment.externalInterviewees\",\"ROLE:ADMIN\"],\"subject\":\"s\",\"body\":\"b\"}}")).isEmpty();
        assertOnly(withAction("{\"action\":\"SEND_EMAIL\",\"mode\":\"AUTOMATIC\",\"params\":{\"recipients\":[\"trigger.assessment\"],"
                + "\"subject\":\"s\",\"body\":\"b\"}}"), "referenceType");

        StringBuilder many = new StringBuilder();
        for (int i = 1; i <= ProcessGraphValidator.MAX_RECIPIENTS + 1; i++) {
            many.append(i > 1 ? "," : "").append("\"USER:").append(i).append('"');
        }
        assertOnly(withAction("{\"action\":\"SEND_EMAIL\",\"mode\":\"AUTOMATIC\",\"params\":{\"recipients\":[" + many
                + "],\"subject\":\"s\",\"body\":\"b\"}}"), "recipients");
    }

    @Test
    void templatesAreParsedAgainstTheFixedPlaceholderList() {
        assertThat(TemplateSyntax.parse("Hello {assessment.name}, see {assessment.link}").ok()).isTrue();
        assertThat(TemplateSyntax.parse("no placeholders").placeholders()).isEmpty();
        for (String broken : List.of("{unknown.thing}", "open {assessment.name", "stray } brace", "{ assessment.name }", "{}")) {
            assertThat(TemplateSyntax.parse(broken).ok()).as(broken).isFalse();
        }
        assertOnly(withAction("{\"action\":\"CREATE_TASK\",\"mode\":\"AUTOMATIC\",\"params\":{\"title\":\"{#evil}\"}}"), "templateSyntax");
        assertOnly(withAction("{\"action\":\"CREATE_TASK\",\"mode\":\"AUTOMATIC\",\"params\":{\"title\":\"" + "x".repeat(256) + "\"}}"),
                "templateTooLong");
        assertOnly(withAction("{\"action\":\"CREATE_TASK\",\"mode\":\"AUTOMATIC\",\"params\":{}}"), "templateRequired");
    }

    @Test
    void createTaskParameters() {
        assertThat(withAction("{\"action\":\"CREATE_TASK\",\"mode\":\"AUTOMATIC\",\"params\":{\"title\":\"t\",\"description\":\"d {task.title}\","
                + "\"assignee\":\"USER:3\",\"dueInDays\":7,\"catalog\":\"SECURITY_CATALOG:1\",\"control\":\"SECURITY_CONTROL:2\","
                + "\"domain\":\"SECURITY_CONTROL_DOMAIN:3\",\"assessment\":\"trigger.assessment\",\"project\":\"GOVERNANCE_PROJECT:4\"}}")).isEmpty();
        assertOnly(withAction("{\"action\":\"CREATE_TASK\",\"mode\":\"AUTOMATIC\",\"params\":{\"title\":\"t\",\"dueInDays\":400}}"), "dueInDays");
        assertOnly(withAction("{\"action\":\"CREATE_TASK\",\"mode\":\"AUTOMATIC\",\"params\":{\"title\":\"t\",\"dueInDays\":\"soon\"}}"), "dueInDays");
        assertOnly(withAction("{\"action\":\"CREATE_TASK\",\"mode\":\"AUTOMATIC\",\"params\":{\"title\":\"t\",\"catalog\":\"USER:1\"}}"),
                        "referenceType");
    }

    @Test
    void createTaskCreatorAndLocalisedTextKeys() {
        assertThat(withAction("{\"action\":\"CREATE_TASK\",\"mode\":\"AUTOMATIC\",\"params\":{\"title\":\"t\","
                + "\"titleKey\":\"process.text.reviewTask.title\",\"descriptionKey\":\"process.text.reviewTask.description\","
                + "\"assignee\":\"trigger.assessment.createdBy\",\"createdBy\":\"trigger.assessment.createdBy\"}}")).isEmpty();
        assertOnly(withAction("{\"action\":\"CREATE_TASK\",\"mode\":\"AUTOMATIC\",\"params\":{\"title\":\"t\",\"titleKey\":\"nav.home\"}}"), "textKey");
        assertOnly(withAction("{\"action\":\"CREATE_TASK\",\"mode\":\"AUTOMATIC\",\"params\":{\"title\":\"t\",\"descriptionKey\":\"process.text.\"}}"), "textKey");
        assertOnly(withAction("{\"action\":\"CREATE_TASK\",\"mode\":\"AUTOMATIC\",\"params\":{\"title\":\"t\",\"createdBy\":\"SECURITY_CATALOG:1\"}}"),
                "referenceType");
    }

    @Test
    void statusChangeParameters() {
        assertThat(withAction("{\"action\":\"CHANGE_ASSESSMENT_STATUS\",\"mode\":\"AUTOMATIC\",\"params\":{\"targetStatus\":\"OPEN\"}}")).isEmpty();
        assertOnly(withAction("{\"action\":\"CHANGE_ASSESSMENT_STATUS\",\"mode\":\"AUTOMATIC\",\"params\":{\"targetStatus\":\"DONE\"}}"), "targetStatus");
        assertOnly(withAction("{\"action\":\"CHANGE_ASSESSMENT_STATUS\",\"mode\":\"AUTOMATIC\",\"params\":{\"targetStatus\":\"CLOSED\"}}"),
                "closedNeedsApproval");
        assertThat(withAction("{\"action\":\"CHANGE_ASSESSMENT_STATUS\",\"mode\":\"APPROVAL_REQUIRED\",\"params\":{\"targetStatus\":\"CLOSED\"}}")).isEmpty();
        assertThat(withAction("{\"action\":\"CHANGE_TASK_STATUS\",\"mode\":\"AUTOMATIC\",\"params\":{\"targetStatus\":\"DONE\",\"task\":\"trigger.task\"}}"))
                .isEmpty();
        assertThat(withAction("{\"action\":\"CHANGE_TASK_STATUS\",\"mode\":\"AUTOMATIC\",\"params\":{\"targetStatus\":\"DONE\",\"task\":\"run.createdTasks\"}}"))
                .isEmpty();
        assertOnly(withAction("{\"action\":\"CHANGE_TASK_STATUS\",\"mode\":\"AUTOMATIC\",\"params\":{\"targetStatus\":\"REVIEW\",\"task\":\"trigger.task\"}}"),
                "targetStatus");
        assertOnly(withAction("{\"action\":\"CHANGE_TASK_STATUS\",\"mode\":\"AUTOMATIC\",\"params\":{\"targetStatus\":\"DONE\"}}"), "referenceRequired");
        assertOnly(withAction("{\"action\":\"CHANGE_TASK_STATUS\",\"mode\":\"AUTOMATIC\",\"params\":{\"targetStatus\":\"DONE\",\"task\":\"trigger.nothing\"}}"),
                "referenceInvalid");
    }

    // ---------------------------------------------------------------- AI decision and approval

    private List<ValidationIssue> withAi(String config) {
        return validate(replace(baseNodes(), "ai1", node("ai1", "AI_DECISION", config)), baseEdges());
    }

    @Test
    void aiDecisionNeedsInstructionContextAndAWhitelistOfOutcomes() {
        String outcome = "{\"action\":\"CHANGE_ASSESSMENT_STATUS\",\"params\":{\"targetStatus\":\"OPEN\"}}";
        assertOnly(withAi("{\"mode\":\"APPROVAL_REQUIRED\",\"contextSelection\":[\"COMMENTS\"],\"allowedOutcomes\":[" + outcome + "]}"), "aiInstruction");
        assertOnly(withAi("{\"instruction\":\"i\",\"mode\":\"APPROVAL_REQUIRED\",\"contextSelection\":[],\"allowedOutcomes\":[" + outcome + "]}"), "aiContext");
        assertOnly(withAi("{\"instruction\":\"i\",\"mode\":\"APPROVAL_REQUIRED\",\"contextSelection\":[\"PASSWORDS\"],\"allowedOutcomes\":[" + outcome + "]}"),
                "aiContext");
        assertOnly(withAi("{\"instruction\":\"i\",\"mode\":\"APPROVAL_REQUIRED\",\"contextSelection\":[\"COMMENTS\"],\"allowedOutcomes\":[]}"), "aiOutcomes");
        assertOnly(withAi("{\"instruction\":\"i\",\"mode\":\"APPROVAL_REQUIRED\",\"contextSelection\":[\"COMMENTS\"],"
                + "\"allowedOutcomes\":[{\"action\":\"RUN_SHELL\"}]}"), "aiOutcome");
        assertOnly(withAi("{\"instruction\":\"i\",\"contextSelection\":[\"COMMENTS\"],\"allowedOutcomes\":[" + outcome + "]}"), "mode");
    }

    @Test
    void aiOutcomesFollowTheSameRulesAsActions() {
        String close = "{\"action\":\"CHANGE_ASSESSMENT_STATUS\",\"params\":{\"targetStatus\":\"CLOSED\"}}";
        assertOnly(withAi("{\"instruction\":\"i\",\"mode\":\"AUTOMATIC\",\"contextSelection\":[\"COMMENTS\"],\"allowedOutcomes\":[" + close + "]}"),
                "closedNeedsApproval");
        assertThat(withAi("{\"instruction\":\"i\",\"mode\":\"APPROVAL_REQUIRED\",\"contextSelection\":[\"COMMENTS\"],\"allowedOutcomes\":[" + close + "]}"))
                .isEmpty();
        assertOnly(withAi("{\"instruction\":\"i\",\"mode\":\"AUTOMATIC\",\"contextSelection\":[\"COMMENTS\"],\"allowedOutcomes\":["
                + "{\"action\":\"SEND_EMAIL\",\"params\":{\"recipients\":[\"x@evil.example\"],\"subject\":\"s\",\"body\":\"b\"}}]}"), "referenceInvalid");
    }

    @Test
    void approvalNeedsAnApprover() {
        assertOnly(validate(replace(baseNodes(), "ap1", node("ap1", "APPROVAL", "{}")), baseEdges()), "referenceRequired");
        assertOnly(validate(replace(baseNodes(), "ap1", node("ap1", "APPROVAL", "{\"approver\":\"ROLE:KING\"}")), baseEdges()), "referenceInvalid");
        assertThat(validate(replace(baseNodes(), "ap1", node("ap1", "APPROVAL", "{\"approver\":\"trigger.assessment.orgUnit.leader\"}")), baseEdges()))
                .isEmpty();
    }

    // ---------------------------------------------------------------- references and process type

    private static ReferenceChecker checker(Set<String> existing, Set<String> inCatalog) {
        return new ReferenceChecker() {
            @Override public boolean exists(EntityRef ref) { return existing.contains(ref.toString()); }
            @Override public boolean belongsToCatalogs(EntityRef ref, Set<Long> catalogIds) { return inCatalog.contains(ref.toString()); }
        };
    }

    @Test
    void referencedEntitiesMustExistAndBelongToTheAssignedCatalogs() {
        List<String> nodes = replace(baseNodes(), "a1", node("a1", "ACTION", "{\"action\":\"CREATE_TASK\",\"mode\":\"AUTOMATIC\","
                + "\"params\":{\"title\":\"t\",\"control\":\"SECURITY_CONTROL:2\",\"assignee\":\"USER:3\"}}"));
        Set<String> all = Set.of("SECURITY_CONTROL:2", "USER:3", "ROLE:INFORMATION_SECURITY_MANAGER");

        assertThat(validate(nodes, baseEdges(), ProcessType.GENERAL, Set.of(), checker(all, Set.of()))).isEmpty();

        List<ValidationIssue> missing = validate(nodes, baseEdges(), ProcessType.GENERAL, Set.of(),
                checker(Set.of("USER:3", "ROLE:INFORMATION_SECURITY_MANAGER"), Set.of()));
        assertOnly(missing, "referenceMissing");
        assertThat(missing.get(0).args()).containsExactly("control", "SECURITY_CONTROL:2");

        // catalog membership only matters for the SECURITY_CATALOG type
        assertOnly(validate(nodes, baseEdges(), ProcessType.SECURITY_CATALOG, Set.of(1L), checker(all, Set.of("USER:3"))), "referenceCatalog");
        assertThat(validate(nodes, baseEdges(), ProcessType.SECURITY_CATALOG, Set.of(1L), checker(all, all))).isEmpty();
    }

    @Test
    void processTypeAndCatalogAssignmentMustMatch() {
        assertOnly(validate(baseNodes(), baseEdges(), ProcessType.SECURITY_CATALOG, Set.of(), null), "catalogRequired");
        assertOnly(validate(baseNodes(), baseEdges(), ProcessType.GENERAL, Set.of(1L), null), "catalogNotAllowed");
        assertThat(validate(baseNodes(), baseEdges(), ProcessType.SECURITY_CATALOG, Set.of(1L), null)).isEmpty();
    }

    // ---------------------------------------------------------------- codec limits

    private static String formatKey(Throwable t) {
        return ((GraphFormatException) t).messageKey();
    }

    @Test
    void codecRejectsMalformedUnknownAndOversizedDocuments() {
        assertThatThrownBy(() -> codec.parse(null)).satisfies(t -> assertThat(formatKey(t)).isEqualTo("process.validation.graphEmptyJson"));
        assertThatThrownBy(() -> codec.parse("{not json")).satisfies(t -> assertThat(formatKey(t)).isEqualTo("process.validation.graphMalformed"));
        assertThatThrownBy(() -> codec.parse("{\"schemaVersion\":1,\"nodes\":[],\"edges\":[],\"script\":\"x\"}"))
                .satisfies(t -> assertThat(formatKey(t)).isEqualTo("process.validation.graphMalformed"));
        assertThatThrownBy(() -> codec.parse("{\"schemaVersion\":1,\"nodes\":[],\"edges\":[]} trailing"))
                .satisfies(t -> assertThat(formatKey(t)).isEqualTo("process.validation.graphMalformed"));
        assertThatThrownBy(() -> codec.parse("{\"schemaVersion\":2,\"nodes\":[],\"edges\":[]}"))
                .satisfies(t -> assertThat(formatKey(t)).isEqualTo("process.validation.graphSchemaVersion"));
        assertThatThrownBy(() -> codec.parse("{\"schemaVersion\":1,\"nodes\":[],\"edges\":[],\"pad\":\"" + "x".repeat(ProcessGraphCodec.MAX_BYTES) + "\"}"))
                .satisfies(t -> assertThat(formatKey(t)).isEqualTo("process.validation.graphTooLarge"));
        assertThatThrownBy(() -> codec.parse("{\"schemaVersion\":1,\"nodes\":[{\"id\":\"a\",\"kind\":\"SCRIPT\"}],\"edges\":[]}"))
                .satisfies(t -> assertThat(formatKey(t)).isEqualTo("process.validation.graphMalformed"));
    }

    @Test
    void codecLimitsNodesEdgesAndNesting() {
        List<String> many = new ArrayList<>();
        for (int i = 0; i <= ProcessGraphCodec.MAX_NODES; i++) {
            many.add(node("n" + i, "END", "{}"));
        }
        assertThatThrownBy(() -> codec.parse(json(many, List.of())))
                .satisfies(t -> assertThat(formatKey(t)).isEqualTo("process.validation.graphTooBig"));

        String deep = "{\"a\":".repeat(30) + "1" + "}".repeat(30);
        assertThatThrownBy(() -> codec.parse(json(List.of(node("t1", "TRIGGER", deep)), List.of())))
                .satisfies(t -> assertThat(formatKey(t)).isEqualTo("process.validation.graphMalformed"));
    }
}
