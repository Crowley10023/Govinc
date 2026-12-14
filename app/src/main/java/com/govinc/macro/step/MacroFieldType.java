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
    ENTITY_LIST,
    /** JSON string, one of the options of the field. */
    CHOICE,
    /** Registered users and freely entered people, see {@link MacroRecipients}. */
    RECIPIENTS,
    /** E-mail text written by the AI or by a person, see {@link EmailContent}. */
    EMAIL_CONTENT
}
