package com.govinc.macro.step;

import java.util.Map;

/** The parsed preset document of a step (schema version 1): field name to preset, in the stored order. */
public record StepPresets(int schemaVersion, Map<String, FieldPreset> fields) {

    public FieldPreset get(String field) {
        return fields.get(field);
    }
}
