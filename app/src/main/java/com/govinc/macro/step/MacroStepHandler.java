package com.govinc.macro.step;

import com.fasterxml.jackson.databind.JsonNode;
import com.govinc.macro.model.MacroStepType;

import java.util.List;
import java.util.Map;

/**
 * One handler per step type (CR-007 D1): its fields, the validation of presets and answers, the permission check and
 * the execution. The wizard and the REST API only use this interface, so a new step type needs no change there.
 */
public interface MacroStepHandler {

    MacroStepType type();

    /** Step types that must occur earlier in the macro (the step works on their result). */
    default List<MacroStepType> requires() {
        return List.of();
    }

    /** The fields of the step in editor order. */
    List<MacroFieldDef> fields();

    /** Whether the current user may perform this step (the same rule as the corresponding page); checked on listing and on run. */
    boolean isPermitted();

    /** A FIXED field that must still be asked because the user has to see it (the AI preview of an e-mail text). */
    default boolean askedWhenFixed(MacroFieldDef field, FieldPreset preset) {
        return false;
    }

    /** Rules that need the interviewees of the macro (an automatic e-mail needs some); called on save and on validity checks. */
    default void checkInterviewees(StepPresets presets, MacroRecipients.Recipients interviewees, MacroIssues issues) {
    }

    /** Fields that must be answered before the given field in the wizard. */
    List<String> dependencies(MacroFieldDef field, StepPresets presets);

    /** The fields in the order they are asked: the editor order, but never before the fields they depend on. */
    List<MacroFieldDef> orderedFields(StepPresets presets);

    /**
     * Static check of the presets of this step: field names, modes, value types, referenced entities and the dependent
     * field rules. {@code earlier} are the types of the steps before this one.
     */
    void validatePresets(StepPresets presets, List<MacroStepType> earlier, MacroIssues issues);

    /** Merges the presets with the answers (keyed by field), validates the result strictly and builds the summary. */
    ResolvedStep resolve(int position, StepPresets presets, Map<String, JsonNode> answers, RunContext context, MacroIssues issues);

    /** Performs the step with the same service and authorization as the corresponding page. */
    StepResult execute(ResolvedStep step, RunContext context);
}
