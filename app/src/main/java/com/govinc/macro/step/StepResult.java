package com.govinc.macro.step;

import com.govinc.macro.model.MacroStepType;

import java.util.Map;

/** What an executed step produced (ids and links for the result page); {@code data} is JSON-friendly. */
public record StepResult(int position, MacroStepType type, Map<String, Object> data) { }
