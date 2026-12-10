package com.govinc.macro.model;

/** The kinds of steps a macro can contain. Each has one {@code MacroStepHandler}. */
public enum MacroStepType {
    /** Creates an assessment through the same service as the create form. */
    CREATE_ASSESSMENT,
    /** Creates the direct link of the assessment created by an earlier step. */
    CREATE_DIRECT_URL,
    /** Sends the invitation e-mail for the assessment created by an earlier step, after the macro has committed. */
    SEND_EMAIL
}
