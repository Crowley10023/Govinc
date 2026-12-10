package com.govinc.macro.step;

/** The value kinds of a step field (decides the JSON type of presets and answers). */
public enum MacroFieldType {
    /** JSON string. */
    TEXT,
    /** JSON boolean. */
    BOOLEAN,
    /** JSON integer. */
    INTEGER,
    /** One entity id (JSON integer), see {@link MacroLookup}. */
    ENTITY,
    /** Array of entity ids. */
    ENTITY_LIST
}
