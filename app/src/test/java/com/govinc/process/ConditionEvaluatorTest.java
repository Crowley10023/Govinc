package com.govinc.process;

import com.govinc.assessment.Assessment;
import com.govinc.assessment.AssessmentControlAnswer;
import com.govinc.assessment.AssessmentDetails;
import com.govinc.assessment.AssessmentDetailsService;
import com.govinc.assessment.AssessmentStatus;
import com.govinc.catalog.SecurityCatalog;
import com.govinc.catalog.SecurityControl;
import com.govinc.governance.GovernanceTask;
import com.govinc.governance.TaskStatus;
import com.govinc.maturity.MaturityAnswer;
import com.govinc.organization.OrgUnit;
import com.govinc.process.definition.graph.GraphNode;
import com.govinc.process.definition.graph.NodeKind;
import com.govinc.process.engine.ConditionEvaluator;
import com.govinc.process.entity.ProcessContext;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** CR-006 D4: structured rules, evaluated by own code; a missing value never matches. */
class ConditionEvaluatorTest {

    private final AssessmentDetailsService details = mock(AssessmentDetailsService.class);
    private final ConditionEvaluator evaluator = new ConditionEvaluator();
    private final LocalDate today = LocalDate.of(2030, 6, 1);
    private Assessment assessment;

    @BeforeEach
    void setUp() {
        ReflectionTestUtils.setField(evaluator, "assessmentDetailsService", details);
        SecurityCatalog catalog = new SecurityCatalog();
        catalog.setId(3L);
        java.util.Set<SecurityControl> controls = new java.util.HashSet<>();
        for (long i = 1; i <= 4; i++) {
            SecurityControl control = new SecurityControl("C" + i, "d", "C-" + i);
            control.setId(i);
            controls.add(control);
        }
        catalog.setSecurityControls(controls);
        OrgUnit unit = new OrgUnit();
        unit.setId(8L);
        assessment = new Assessment();
        assessment.setId(5L);
        assessment.setStatus(AssessmentStatus.REVIEW);
        assessment.setSecurityCatalog(catalog);
        assessment.setOrgUnit(unit);
    }

    private static GraphNode condition(String combinator, String... rules) {
        String json = (combinator == null ? "" : "\"combinator\":\"" + combinator + "\",") + "\"rules\":[" + String.join(",", rules) + "]";
        try {
            return new GraphNode("c", NodeKind.CONDITION, "c", 0, 0,
                    new com.fasterxml.jackson.databind.ObjectMapper().readValue("{" + json + "}", Map.class));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static String rule(String field, String operator, String value) {
        return "{\"field\":\"" + field + "\",\"operator\":\"" + operator + "\",\"value\":" + value + "}";
    }

    private boolean eval(GraphNode node, ProcessContext context) {
        return evaluator.evaluate(node, context, today);
    }

    private ProcessContext assessmentContext() {
        return new ProcessContext(assessment, null, null);
    }

    private void answered(int answeredControls, int notApplicable) {
        AssessmentDetails d = new AssessmentDetails();
        for (SecurityControl control : assessment.getEffectiveControls()) {
            if (answeredControls > 0) {
                d.getControlAnswers().add(new AssessmentControlAnswer(control, new MaturityAnswer("m", "m")));
                answeredControls--;
            } else if (notApplicable > 0) {
                AssessmentControlAnswer na = new AssessmentControlAnswer(control, null);
                na.setIsNotApplicable(true);
                d.getControlAnswers().add(na);
                notApplicable--;
            }
        }
        when(details.findByAssessmentId(5L)).thenReturn(Optional.of(d));
    }

    @Test
    void statusAndEntityRulesCompareTextually() {
        assertThat(eval(condition(null, rule("assessment.status", "EQ", "\"REVIEW\"")), assessmentContext())).isTrue();
        assertThat(eval(condition(null, rule("assessment.status", "NE", "\"REVIEW\"")), assessmentContext())).isFalse();
        assertThat(eval(condition(null, rule("assessment.status", "IN", "[\"OPEN\",\"REVIEW\"]")), assessmentContext())).isTrue();
        assertThat(eval(condition(null, rule("assessment.status", "NOT_IN", "[\"OPEN\",\"REVIEW\"]")), assessmentContext())).isFalse();
        assertThat(eval(condition(null, rule("assessment.catalog", "EQ", "\"SECURITY_CATALOG:3\"")), assessmentContext())).isTrue();
        assertThat(eval(condition(null, rule("assessment.catalog", "EQ", "\"SECURITY_CATALOG:4\"")), assessmentContext())).isFalse();
        assertThat(eval(condition(null, rule("assessment.orgUnit", "IN", "[\"ORG_UNIT:8\"]")), assessmentContext())).isTrue();
    }

    @Test
    void answeredRatioCountsAnsweredAndNotApplicableControls() {
        answered(2, 1);
        assertThat(eval(condition(null, rule("assessment.answeredRatio", "EQ", "0.75")), assessmentContext())).isTrue();
        assertThat(eval(condition(null, rule("assessment.answeredRatio", "LT", "0.8")), assessmentContext())).isTrue();
        assertThat(eval(condition(null, rule("assessment.answeredRatio", "GE", "0.8")), assessmentContext())).isFalse();
        assertThat(eval(condition(null, rule("assessment.answeredRatio", "GT", "0.5")), assessmentContext())).isTrue();
        assertThat(eval(condition(null, rule("assessment.answeredRatio", "LE", "0.75")), assessmentContext())).isTrue();
        assertThat(eval(condition(null, rule("assessment.answeredRatio", "NE", "0.75")), assessmentContext())).isFalse();
    }

    @Test
    void answeredRatioWithoutDetailsOrControls() {
        when(details.findByAssessmentId(5L)).thenReturn(Optional.empty());
        assertThat(eval(condition(null, rule("assessment.answeredRatio", "EQ", "0")), assessmentContext())).isTrue();
        assessment.setSecurityCatalog(null);
        assertThat(eval(condition(null, rule("assessment.answeredRatio", "EQ", "1")), assessmentContext())).isTrue();
    }

    @Test
    void taskRulesUseStatusAndDaysUntilDue() {
        GovernanceTask task = new GovernanceTask();
        task.setStatus(TaskStatus.DONE);
        task.setDueDate(today.plusDays(3));
        ProcessContext context = new ProcessContext(null, task, null);
        assertThat(eval(condition(null, rule("task.status", "EQ", "\"DONE\"")), context)).isTrue();
        assertThat(eval(condition(null, rule("task.dueInDays", "LE", "3")), context)).isTrue();
        assertThat(eval(condition(null, rule("task.dueInDays", "LT", "3")), context)).isFalse();
        task.setDueDate(today.minusDays(2));
        assertThat(eval(condition(null, rule("task.dueInDays", "LT", "0")), context)).isTrue();
        task.setDueDate(null);
        assertThat(eval(condition(null, rule("task.dueInDays", "LT", "100")), context)).isFalse();
    }

    @Test
    void aTaskContextReachesTheAssessmentOfTheTask() {
        GovernanceTask task = new GovernanceTask();
        task.setStatus(TaskStatus.IDENTIFIED);
        task.setAssessment(assessment);
        assertThat(eval(condition(null, rule("assessment.status", "EQ", "\"REVIEW\"")), new ProcessContext(null, task, null))).isTrue();
    }

    @Test
    void aRuleWithoutValueInTheContextIsFalseEvenForNegations() {
        ProcessContext assessmentOnly = assessmentContext();
        assertThat(eval(condition(null, rule("task.status", "EQ", "\"DONE\"")), assessmentOnly)).isFalse();
        assertThat(eval(condition(null, rule("task.status", "NE", "\"DONE\"")), assessmentOnly)).isFalse();
        assertThat(eval(condition(null, rule("task.status", "NOT_IN", "[\"DONE\"]")), assessmentOnly)).isFalse();
        assessment.setOrgUnit(null);
        assertThat(eval(condition(null, rule("assessment.orgUnit", "NE", "\"ORG_UNIT:8\"")), assessmentOnly)).isFalse();
        assertThat(eval(condition(null, rule("assessment.status", "EQ", "\"REVIEW\"")), new ProcessContext(null, null, null))).isFalse();
    }

    @Test
    void rulesCombineWithAndByDefaultAndOrOnRequest() {
        String yes = rule("assessment.status", "EQ", "\"REVIEW\"");
        String no = rule("assessment.status", "EQ", "\"OPEN\"");
        assertThat(eval(condition(null, yes, yes), assessmentContext())).isTrue();
        assertThat(eval(condition(null, yes, no), assessmentContext())).isFalse();
        assertThat(eval(condition("AND", yes, no), assessmentContext())).isFalse();
        assertThat(eval(condition("OR", no, yes), assessmentContext())).isTrue();
        assertThat(eval(condition("OR", no, no), assessmentContext())).isFalse();
    }

    @Test
    void malformedRulesAreFalseNotErrors() {
        for (String broken : List.of(rule("assessment.secret", "EQ", "\"x\""), rule("assessment.status", "WHATEVER", "\"x\""),
                rule("assessment.status", "IN", "\"OPEN\""), rule("assessment.answeredRatio", "GT", "\"abc\""), "\"text\"")) {
            assertThat(eval(condition(null, broken), assessmentContext())).as(broken).isFalse();
        }
        assertThat(eval(condition(null), assessmentContext())).isFalse();
    }
}
