package com.govinc.process.engine;

import com.govinc.assessment.Assessment;
import com.govinc.assessment.AssessmentControlAnswer;
import com.govinc.assessment.AssessmentDetailsService;
import com.govinc.assessment.CiaService;
import com.govinc.assessment.ProtectionLevel;
import com.govinc.governance.GovernanceTask;
import com.govinc.process.definition.graph.ConditionField;
import com.govinc.process.definition.graph.ConditionOperator;
import com.govinc.process.definition.graph.GraphNode;
import com.govinc.process.entity.EntityRef;
import com.govinc.process.entity.EntityType;
import com.govinc.process.entity.ProcessContext;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * CR-006 D4: conditions are structured rules (field, operator, value) evaluated here, never a script. A rule whose
 * field has no value in the context (for example a task rule in an assessment run) is false.
 */
@Component
public class ConditionEvaluator {

    @Autowired
    private AssessmentDetailsService assessmentDetailsService;

    public boolean evaluate(GraphNode node, ProcessContext context, LocalDate today) {
        boolean any = "OR".equals(node.text("combinator"));
        Object rules = node.config().get("rules");
        if (!(rules instanceof List<?> list) || list.isEmpty()) {
            return false;
        }
        for (Object entry : list) {
            boolean result = entry instanceof Map<?, ?> rule && evaluateRule(rule, context, today);
            if (any && result) {
                return true;
            }
            if (!any && !result) {
                return false;
            }
        }
        return !any;
    }

    private boolean evaluateRule(Map<?, ?> rule, ProcessContext context, LocalDate today) {
        ConditionField field = ConditionField.byPath(rule.get("field") instanceof String s ? s : null).orElse(null);
        ConditionOperator operator;
        try {
            operator = ConditionOperator.valueOf(String.valueOf(rule.get("operator")));
        } catch (IllegalArgumentException e) {
            return false;
        }
        if (field == null) {
            return false;
        }
        Object actual = actualValue(field, context, today);
        if (actual == null) {
            return false;
        }
        Object expected = rule.get("value");
        if (operator.isList()) {
            if (!(expected instanceof List<?> items)) {
                return false;
            }
            List<String> texts = items.stream().map(String::valueOf).collect(Collectors.toList());
            boolean contained = texts.contains(String.valueOf(actual));
            return operator == ConditionOperator.IN ? contained : !contained;
        }
        if (field.kind() == ConditionField.Kind.NUMBER) {
            double left = ((Number) actual).doubleValue();
            double right;
            try {
                right = Double.parseDouble(String.valueOf(expected));
            } catch (NumberFormatException e) {
                return false;
            }
            return switch (operator) {
                case EQ -> left == right;
                case NE -> left != right;
                case LT -> left < right;
                case LE -> left <= right;
                case GT -> left > right;
                case GE -> left >= right;
                default -> false;
            };
        }
        boolean equal = String.valueOf(actual).equals(String.valueOf(expected));
        return operator == ConditionOperator.EQ ? equal : operator == ConditionOperator.NE && !equal;
    }

    private Object actualValue(ConditionField field, ProcessContext context, LocalDate today) {
        Assessment assessment = assessmentOf(context);
        GovernanceTask task = context.task();
        switch (field) {
            case ASSESSMENT_STATUS:
                return assessment == null ? null : assessment.getStatus().name();
            case ASSESSMENT_CATALOG:
                return assessment == null || assessment.getSecurityCatalog() == null ? null
                        : EntityRef.of(EntityType.SECURITY_CATALOG, assessment.getSecurityCatalog().getId()).toString();
            case ASSESSMENT_ORG_UNIT:
                return assessment == null || assessment.getOrgUnit() == null ? null
                        : EntityRef.of(EntityType.ORG_UNIT, assessment.getOrgUnit().getId()).toString();
            case ASSESSMENT_ANSWERED_RATIO:
                return assessment == null ? null : answeredRatio(assessment);
            case ASSESSMENT_CRITICALITY:
            case ASSESSMENT_CONFIDENTIALITY:
            case ASSESSMENT_INTEGRITY:
            case ASSESSMENT_AVAILABILITY:
                return protectionLevel(assessment, field);
            case TASK_STATUS:
                return task == null ? null : task.getStatus().name();
            case TASK_DUE_IN_DAYS:
                return task == null || task.getDueDate() == null ? null : (Number) ChronoUnit.DAYS.between(today, task.getDueDate());
            default:
                return null;
        }
    }

    /** The CIA level (or the derived criticality) as text; null when the catalog has no CIA or the level is not set, so the rule is false. */
    private static String protectionLevel(Assessment assessment, ConditionField field) {
        if (!CiaService.isEnabled(assessment)) {
            return null;
        }
        ProtectionLevel level = switch (field) {
            case ASSESSMENT_CRITICALITY -> assessment.getCriticality();
            case ASSESSMENT_CONFIDENTIALITY -> assessment.getConfidentiality();
            case ASSESSMENT_INTEGRITY -> assessment.getIntegrity();
            default -> assessment.getAvailability();
        };
        return level == null ? null : level.name();
    }

    private static Assessment assessmentOf(ProcessContext context) {
        if (context.assessment() != null) {
            return context.assessment();
        }
        return context.task() != null ? context.task().getAssessment() : null;
    }

    /** Share of the assessment's controls that are answered or marked not applicable; 1.0 for an assessment without controls. */
    double answeredRatio(Assessment assessment) {
        int total = assessment.getEffectiveControls().size();
        if (total == 0) {
            return 1.0;
        }
        long answered = assessmentDetailsService.findByAssessmentId(assessment.getId())
                .map(details -> details.getControlAnswers().stream()
                        .filter(a -> a.getSecurityControl() != null)
                        .filter(a -> a.getMaturityAnswer() != null || Boolean.TRUE.equals(a.getIsNotApplicable()))
                        .map(AssessmentControlAnswer::getSecurityControl)
                        .distinct().count())
                .orElse(0L);
        return Math.min(1.0, (double) answered / total);
    }
}
