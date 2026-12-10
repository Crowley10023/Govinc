package com.govinc.macro.service;

import com.fasterxml.jackson.databind.JsonNode;

import java.util.List;

/**
 * The editable content of a macro as sent by the editor; {@code type} and {@code presets} are validated by the service.
 * {@code interviewees} is the optional document of {@code MacroRecipients} (null = none).
 */
public record MacroDraft(String name, String description, String icon, boolean active, List<StepDraft> steps,
                         JsonNode interviewees) {

    public MacroDraft(String name, String description, String icon, boolean active, List<StepDraft> steps) {
        this(name, description, icon, active, steps, null);
    }

    /** @param type the step type name; {@code presets} the preset document (schema version 1) */
    public record StepDraft(String type, JsonNode presets) { }
}
