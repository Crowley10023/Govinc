package com.govinc.macro.step;

/** How a field of a step is treated in the wizard. */
public enum MacroFieldMode {
    /** The value is set and not asked; shown read-only in the summary. */
    FIXED,
    /** The value is pre-filled; the field is asked and can be changed. */
    DEFAULT,
    /** No value; the field is asked. */
    ASK
}
