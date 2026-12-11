package com.govinc.macro.service;

import com.fasterxml.jackson.databind.JsonNode;

import java.util.List;

/**
 * The editable content of a macro as sent by the editor; {@code type} and {@code presets} are validated by the service.
 */
public record MacroDraft(String name, String description, String icon, boolean active, List<StepDraft> steps) {

    /** @param type the step type name; {@code presets} the preset document (schema version 1) */
    public record StepDraft(String type, JsonNode presets) { }
}
