package com.govinc.macro.step;

import java.util.List;

/**
 * One field of a step type.
 *
 * @param name         JSON key in presets and answers
 * @param type         value kind
 * @param lookup       entity kind for {@code ENTITY} / {@code ENTITY_LIST} fields, else null
 * @param required     a required field must be present in the presets with a value (FIXED/DEFAULT) or be asked (ASK)
 * @param dependsOn    fields that are asked before this one (dependent selections)
 * @param placeholders the text may contain name placeholders such as {@code {year}}
 * @param options      the allowed values of a {@code CHOICE} field, else empty
 * @param modes        the modes the editor offers for this field and the validation accepts
 */
public record MacroFieldDef(String name, MacroFieldType type, MacroLookup lookup, boolean required,
                            List<String> dependsOn, boolean placeholders, List<String> options,
                            List<MacroFieldMode> modes) {

    private static final List<MacroFieldMode> ALL_MODES = List.of(MacroFieldMode.values());

    public static MacroFieldDef text(String name, boolean required, boolean placeholders) {
        return new MacroFieldDef(name, MacroFieldType.TEXT, null, required, List.of(), placeholders, List.of(), ALL_MODES);
    }

    public static MacroFieldDef bool(String name) {
        return new MacroFieldDef(name, MacroFieldType.BOOLEAN, null, false, List.of(), false, List.of(), ALL_MODES);
    }

    public static MacroFieldDef integer(String name) {
        return new MacroFieldDef(name, MacroFieldType.INTEGER, null, false, List.of(), false, List.of(), ALL_MODES);
    }

    public static MacroFieldDef entity(String name, MacroLookup lookup, boolean required, String... dependsOn) {
        return new MacroFieldDef(name, MacroFieldType.ENTITY, lookup, required, List.of(dependsOn), false, List.of(), ALL_MODES);
    }

    public static MacroFieldDef entities(String name, MacroLookup lookup, String... dependsOn) {
        return new MacroFieldDef(name, MacroFieldType.ENTITY_LIST, lookup, false, List.of(dependsOn), false, List.of(), ALL_MODES);
    }

    public static MacroFieldDef choice(String name, String... options) {
        return new MacroFieldDef(name, MacroFieldType.CHOICE, null, true, List.of(), false, List.of(options), ALL_MODES);
    }

    /** Recipients: FIXED = automatic (the interviewees of the macro), ASK = the user is asked; no preset value. */
    public static MacroFieldDef recipients(String name) {
        return new MacroFieldDef(name, MacroFieldType.RECIPIENTS, null, true, List.of(), false, List.of(),
                List.of(MacroFieldMode.FIXED, MacroFieldMode.ASK));
    }

    public static MacroFieldDef emailContent(String name) {
        return new MacroFieldDef(name, MacroFieldType.EMAIL_CONTENT, null, true, List.of(), false, List.of(), ALL_MODES);
    }
}
