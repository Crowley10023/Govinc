package com.govinc.macro.step;

import com.govinc.macro.model.MacroStepType;

import java.util.List;
import java.util.Map;

/**
 * A step whose presets and answers are merged and validated. {@code values} are the typed values the handler executes
 * with; {@code summary} is what the wizard shows on its last page (fixed values included).
 */
public record ResolvedStep(int position, MacroStepType type, Map<String, Object> values, List<SummaryEntry> summary) {

    /**
     * @param value   JSON-friendly value (text, boolean, number, list of ids), null = none
     * @param display human readable value (entity names, resolved name), a string or a list of strings; null = none
     */
    public record SummaryEntry(String field, String label, MacroFieldMode mode, Object value, Object display) { }
}
