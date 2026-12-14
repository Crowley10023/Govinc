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
 * @param absentMode   the mode of a field that has no preset (macros saved before the field existed): ASK for every field,
 *                     FIXED (= empty, not asked) for fields that were added later and must not change old macros
 */
public record MacroFieldDef(String name, MacroFieldType type, MacroLookup lookup, boolean required,
                            List<String> dependsOn, boolean placeholders, List<String> options,
                            List<MacroFieldMode> modes, MacroFieldMode absentMode) {

    public MacroFieldDef(String name, MacroFieldType type, MacroLookup lookup, boolean required,
                         List<String> dependsOn, boolean placeholders, List<String> options, List<MacroFieldMode> modes) {
        this(name, type, lookup, required, dependsOn, placeholders, options, modes, MacroFieldMode.ASK);
    }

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

    /** Registered users and free entries that may stay empty; added after macros existed, so old macros neither ask nor set it. */
    public static MacroFieldDef optionalRecipients(String name) {
        return new MacroFieldDef(name, MacroFieldType.RECIPIENTS, null, false, List.of(), false, List.of(), ALL_MODES, MacroFieldMode.FIXED);
    }

    public static MacroFieldDef choice(String name, String... options) {
        return new MacroFieldDef(name, MacroFieldType.CHOICE, null, true, List.of(), false, List.of(options), ALL_MODES);
    }

    /**
     * A choice that may stay empty and was added after macros existed: without a preset it is empty and not asked, so old
     * macros keep their wizard. The options should include a "none" value of their own (the wizard has no empty entry).
     */
    public static MacroFieldDef optionalChoice(String name, String... options) {
        return new MacroFieldDef(name, MacroFieldType.CHOICE, null, false, List.of(), false, List.of(options), ALL_MODES, MacroFieldMode.FIXED);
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
