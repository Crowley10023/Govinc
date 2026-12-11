package com.govinc.process.definition.graph;

import com.govinc.assessment.AssessmentStatus;
import com.govinc.assessment.ProtectionLevel;
import com.govinc.governance.TaskStatus;
import com.govinc.process.entity.EntityRef;

import java.util.Arrays;
import java.util.Optional;
import java.util.Set;

/** The fields a condition rule may test. The list is closed: there is no free-form expression. */
public enum ConditionField {
    ASSESSMENT_STATUS("assessment.status", Kind.ASSESSMENT_STATUS),
    ASSESSMENT_CATALOG("assessment.catalog", Kind.ENTITY),
    ASSESSMENT_ORG_UNIT("assessment.orgUnit", Kind.ENTITY),
    ASSESSMENT_ANSWERED_RATIO("assessment.answeredRatio", Kind.NUMBER),
    ASSESSMENT_CRITICALITY("assessment.criticality", Kind.PROTECTION_LEVEL),
    ASSESSMENT_CONFIDENTIALITY("assessment.confidentiality", Kind.PROTECTION_LEVEL),
    ASSESSMENT_INTEGRITY("assessment.integrity", Kind.PROTECTION_LEVEL),
    ASSESSMENT_AVAILABILITY("assessment.availability", Kind.PROTECTION_LEVEL),
    TASK_STATUS("task.status", Kind.TASK_STATUS),
    TASK_DUE_IN_DAYS("task.dueInDays", Kind.NUMBER);

    /** Type of the value a field is compared with. */
    public enum Kind { NUMBER, ASSESSMENT_STATUS, TASK_STATUS, ENTITY, PROTECTION_LEVEL }

    private final String path;
    private final Kind kind;

    ConditionField(String path, Kind kind) {
        this.path = path;
        this.kind = kind;
    }

    public String path() { return path; }

    public Kind kind() { return kind; }

    public static Optional<ConditionField> byPath(String path) {
        return Arrays.stream(values()).filter(f -> f.path.equals(path)).findFirst();
    }

    public Set<ConditionOperator> operators() {
        return kind == Kind.NUMBER ? ConditionOperator.NUMERIC : ConditionOperator.EQUALITY;
    }

    /** Whether the text is a valid value for this field. */
    public boolean acceptsValue(String value) {
        if (value == null || value.isBlank()) {
            return false;
        }
        try {
            switch (kind) {
                case NUMBER -> Double.parseDouble(value);
                case ASSESSMENT_STATUS -> AssessmentStatus.valueOf(value);
                case TASK_STATUS -> TaskStatus.valueOf(value);
                case PROTECTION_LEVEL -> ProtectionLevel.valueOf(value);
                case ENTITY -> {
                    return EntityRef.parse(value).isPresent();
                }
            }
            return true;
        } catch (IllegalArgumentException e) {
            return false;
        }
    }
}
