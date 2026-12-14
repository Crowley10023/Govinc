package com.govinc.process.definition.graph;

import java.util.EnumSet;
import java.util.Set;

/** Comparison operators of a condition rule. */
public enum ConditionOperator {
    EQ, NE, LT, LE, GT, GE, IN, NOT_IN;

    public static final Set<ConditionOperator> NUMERIC = EnumSet.allOf(ConditionOperator.class);
    public static final Set<ConditionOperator> EQUALITY = EnumSet.of(EQ, NE, IN, NOT_IN);

    public boolean isList() {
        return this == IN || this == NOT_IN;
    }
}
