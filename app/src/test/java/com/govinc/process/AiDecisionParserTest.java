package com.govinc.process;

import com.govinc.process.ai.AiDecisionParser;
import com.govinc.process.ai.AiDecisionParser.AllowedOutcome;
import com.govinc.process.definition.graph.ActionType;
import com.govinc.process.engine.AiDecision;
import com.govinc.process.engine.ProcessActionException;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** CR-006 PE-44: the AI cannot cause an action outside the allowed outcomes - tested with malicious answers. */
class AiDecisionParserTest {

    private final AiDecisionParser parser = new AiDecisionParser();

    private final List<AllowedOutcome> allowed = List.of(
            new AllowedOutcome(ActionType.CREATE_TASK, Map.of("title", "Rework", "assignee", "trigger.assessment.createdBy")),
            new AllowedOutcome(ActionType.SEND_EMAIL, Map.of("recipients", List.of("trigger.assessment.interviewees"), "subject", "Info", "body", "Hello")),
            new AllowedOutcome(ActionType.CHANGE_ASSESSMENT_STATUS, Map.of("targetStatus", "OPEN")));

    private static String decision(String action, String params, String confidence) {
        return "{\"decisions\":[{\"action\":\"" + action + "\"" + (params == null ? "" : ",\"params\":" + params)
                + ",\"rationale\":\"because\",\"confidence\":" + confidence + "}]}";
    }

    private void assertRejected(String answer) {
        assertThatThrownBy(() -> parser.parse(answer, allowed)).isInstanceOf(ProcessActionException.class)
                .hasMessageStartingWith("The AI answer was rejected");
    }

    // ---------------------------------------------------------------- valid answers

    @Test
    void allowedDecisionsKeepTheFixedParametersAndTakeOnlyTheFreeText() {
        List<AiDecision> decisions = parser.parse(decision("CREATE_TASK", "{\"title\":\"Rework identity domain\",\"description\":\"3 controls open\"}", "0.8"), allowed);
        assertThat(decisions).singleElement().satisfies(d -> {
            assertThat(d.action()).isEqualTo(ActionType.CREATE_TASK);
            assertThat(d.params()).containsEntry("title", "Rework identity domain").containsEntry("description", "3 controls open")
                    .containsEntry("assignee", "trigger.assessment.createdBy");
            assertThat(d.rationale()).isEqualTo("because");
            assertThat(d.confidence()).isEqualTo(0.8);
        });
    }

    @Test
    void textWrittenByTheAiIsMarkedAndFixedOutcomesAreNot() {
        assertThat(parser.parse(decision("CREATE_TASK", "{\"title\":\"AI title\"}", "0.8"), allowed).get(0).params())
                .containsEntry(AiDecisionParser.AI_GENERATED, Boolean.TRUE);
        assertThat(parser.parse(decision("CHANGE_ASSESSMENT_STATUS", null, "1"), allowed).get(0).params())
                .doesNotContainKey(AiDecisionParser.AI_GENERATED);
        assertThat(parser.parse(decision("CREATE_TASK", null, "1"), allowed).get(0).params()).doesNotContainKey(AiDecisionParser.AI_GENERATED);
        // the AI cannot switch the marker off or smuggle it in
        assertRejected(decision("CREATE_TASK", "{\"aiGenerated\":false}", "0.5"));
    }

    @Test
    void anAnswerWithoutParamsUsesTheDesignersParameters() {
        List<AiDecision> decisions = parser.parse(decision("CHANGE_ASSESSMENT_STATUS", null, "1"), allowed);
        assertThat(decisions.get(0).params()).containsExactly(Map.entry("targetStatus", "OPEN"));
        assertThat(parser.parse(decision("SEND_EMAIL", "{\"body\":\"Please finish the assessment\"}", "0"), allowed).get(0).params())
                .containsEntry("body", "Please finish the assessment").containsEntry("subject", "Info")
                .containsEntry("recipients", List.of("trigger.assessment.interviewees"));
    }

    @Test
    void noDecisionsIsAValidAnswerAndFencedJsonIsAccepted() {
        assertThat(parser.parse("{\"decisions\":[]}", allowed)).isEmpty();
        assertThat(parser.parse("```json\n" + decision("CHANGE_ASSESSMENT_STATUS", null, "0.5") + "\n```", allowed)).hasSize(1);
    }

    @Test
    void severalStatusOutcomesAreToldApartByTheirTargetStatus() {
        List<AllowedOutcome> two = List.of(new AllowedOutcome(ActionType.CHANGE_ASSESSMENT_STATUS, Map.of("targetStatus", "OPEN")),
                new AllowedOutcome(ActionType.CHANGE_ASSESSMENT_STATUS, Map.of("targetStatus", "REVIEW")));
        assertThat(parser.parse(decision("CHANGE_ASSESSMENT_STATUS", "{\"targetStatus\":\"REVIEW\"}", "0.5"), two).get(0).params())
                .containsEntry("targetStatus", "REVIEW");
        assertThatThrownBy(() -> parser.parse(decision("CHANGE_ASSESSMENT_STATUS", null, "0.5"), two)).isInstanceOf(ProcessActionException.class);
        assertThatThrownBy(() -> parser.parse(decision("CHANGE_ASSESSMENT_STATUS", "{\"targetStatus\":\"CLOSED\"}", "0.5"), two))
                .isInstanceOf(ProcessActionException.class);
    }

    // ---------------------------------------------------------------- malicious or broken answers

    @Test
    void actionsOutsideTheAllowedOutcomesAreRejected() {
        assertRejected(decision("CHANGE_TASK_STATUS", "{\"targetStatus\":\"DONE\"}", "0.5"));
        assertRejected(decision("DELETE_EVERYTHING", null, "0.5"));
        assertRejected(decision("create_task", null, "0.5"));
        assertRejected("{\"decisions\":[{\"action\":null,\"confidence\":1}]}");
        assertRejected("{\"decisions\":[{\"confidence\":1}]}");
    }

    @Test
    void theAiCannotChooseRecipientsAssigneesStatusesOrIds() {
        assertRejected(decision("SEND_EMAIL", "{\"recipients\":[\"attacker@evil.example\"]}", "0.5"));
        assertRejected(decision("CREATE_TASK", "{\"title\":\"t\",\"assignee\":\"USER:1\"}", "0.5"));
        assertRejected(decision("CREATE_TASK", "{\"title\":\"t\",\"control\":\"SECURITY_CONTROL:1\"}", "0.5"));
        assertRejected(decision("CREATE_TASK", "{\"title\":\"t\",\"project\":\"GOVERNANCE_PROJECT:1\"}", "0.5"));
        assertRejected(decision("CHANGE_ASSESSMENT_STATUS", "{\"targetStatus\":\"CLOSED\"}", "0.5"));
        assertRejected(decision("CHANGE_ASSESSMENT_STATUS", "{\"assessment\":\"ASSESSMENT:99\"}", "0.5"));
        assertRejected(decision("CREATE_TASK", "{\"title\":\"t\",\"dueInDays\":0}", "0.5"));
        assertRejected(decision("CREATE_TASK", "{\"subject\":\"s\"}", "0.5"));
    }

    @Test
    void unknownFieldsWrongTypesAndOversizedTextAreRejected() {
        assertRejected("{\"decisions\":[{\"action\":\"CREATE_TASK\",\"confidence\":1,\"command\":\"rm -rf\"}]}");
        assertRejected("{\"decisions\":[],\"extra\":true}");
        assertRejected("{\"other\":[]}");
        assertRejected("{\"decisions\":{\"action\":\"CREATE_TASK\"}}");
        assertRejected("{\"decisions\":[\"CREATE_TASK\"]}");
        assertRejected(decision("CREATE_TASK", "\"title\"", "0.5"));
        assertRejected(decision("CREATE_TASK", "{\"title\":123}", "0.5"));
        assertRejected(decision("CREATE_TASK", "{\"title\":\"" + "x".repeat(256) + "\"}", "0.5"));
        assertRejected(decision("SEND_EMAIL", "{\"subject\":\"" + "x".repeat(201) + "\"}", "0.5"));
    }

    @Test
    void confidenceAndRationaleMustBeSane() {
        assertRejected(decision("CREATE_TASK", null, "1.5"));
        assertRejected(decision("CREATE_TASK", null, "-0.1"));
        assertRejected(decision("CREATE_TASK", null, "\"high\""));
        assertRejected("{\"decisions\":[{\"action\":\"CREATE_TASK\"}]}");
        assertRejected("{\"decisions\":[{\"action\":\"CREATE_TASK\",\"confidence\":0.5,\"rationale\":42}]}");
        List<AiDecision> longRationale = parser.parse("{\"decisions\":[{\"action\":\"CREATE_TASK\",\"confidence\":0.5,\"rationale\":\""
                + "r".repeat(2000) + "\"}]}", allowed);
        assertThat(longRationale.get(0).rationale()).hasSize(AiDecisionParser.MAX_RATIONALE);
    }

    @Test
    void tooManyDecisionsAreRejected() {
        String one = "{\"action\":\"CREATE_TASK\",\"confidence\":0.5}";
        assertThat(parser.parse("{\"decisions\":[" + String.join(",", java.util.Collections.nCopies(AiDecisionParser.MAX_DECISIONS, one)) + "]}", allowed))
                .hasSize(AiDecisionParser.MAX_DECISIONS);
        assertRejected("{\"decisions\":[" + String.join(",", java.util.Collections.nCopies(AiDecisionParser.MAX_DECISIONS + 1, one)) + "]}");
    }

    @Test
    void invalidOrEmptyJsonIsRejectedWithoutQuotingTheAnswer() {
        for (String answer : new String[] {null, "", "   ", "I think you should close the assessment.", "{\"decisions\":[", "{\"decisions\":[]} and more",
                "[]", "null", "42"}) {
            assertRejected(answer);
        }
        String secret = "SECRET-TOKEN-1234";
        assertThatThrownBy(() -> parser.parse("not json " + secret, allowed)).isInstanceOf(ProcessActionException.class)
                .satisfies(e -> assertThat(e.getMessage()).doesNotContain(secret));
        assertThatThrownBy(() -> parser.parse(decision(secret, null, "0.5"), allowed)).satisfies(e -> assertThat(e.getMessage()).doesNotContain(secret));
    }
}
