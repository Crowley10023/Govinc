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
 */
public record MacroFieldDef(String name, MacroFieldType type, MacroLookup lookup, boolean required,
                            List<String> dependsOn, boolean placeholders) {

    public static MacroFieldDef text(String name, boolean required, boolean placeholders) {
        return new MacroFieldDef(name, MacroFieldType.TEXT, null, required, List.of(), placeholders);
    }

    public static MacroFieldDef bool(String name) {
        return new MacroFieldDef(name, MacroFieldType.BOOLEAN, null, false, List.of(), false);
    }

    public static MacroFieldDef integer(String name) {
        return new MacroFieldDef(name, MacroFieldType.INTEGER, null, false, List.of(), false);
    }

    public static MacroFieldDef entity(String name, MacroLookup lookup, boolean required, String... dependsOn) {
        return new MacroFieldDef(name, MacroFieldType.ENTITY, lookup, required, List.of(dependsOn), false);
    }

    public static MacroFieldDef entities(String name, MacroLookup lookup, String... dependsOn) {
        return new MacroFieldDef(name, MacroFieldType.ENTITY_LIST, lookup, false, List.of(dependsOn), false);
    }
}
