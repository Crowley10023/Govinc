package com.govinc.macro.step;

import com.fasterxml.jackson.databind.JsonNode;

/** The preset of one field: its mode and (FIXED/DEFAULT) its value; a FIXED optional field may have no value = none. */
public record FieldPreset(MacroFieldMode mode, JsonNode value) {

    public boolean hasValue() {
        return value != null && !value.isNull();
    }
}
