package com.govinc.macro.service;

import com.govinc.macro.model.Macro;
import com.govinc.macro.model.MacroRepository;
import com.govinc.macro.model.MacroStep;
import com.govinc.macro.model.MacroStepType;
import com.govinc.macro.model.UserLandingMacroRepository;
import com.govinc.macro.step.MacroIcons;
import com.govinc.macro.step.MacroIssue;
import com.govinc.macro.step.MacroIssues;
import com.govinc.macro.step.MacroPresetCodec;
import com.govinc.macro.step.MacroPresetException;
import com.govinc.macro.step.MacroStepHandler;
import com.govinc.macro.step.MacroStepHandlers;
import com.govinc.macro.step.StepPresets;
import com.govinc.user.User;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

/**
 * Macro management (CR-007 point 1): validation, create, update, delete and the visibility rule of D4 - a macro is
 * offered to a user only if it is active, valid (every referenced entity still exists) and the user may perform every
 * step. Rights are always those of the current user, evaluated by the same methods as the corresponding pages.
 */
@Service
public class MacroService {

    public static final int MAX_STEPS = 10;
    public static final int MAX_NAME = 200;
    public static final int MAX_DESCRIPTION = 2000;

    /** A step that passed validation: its type, parsed presets and the canonical JSON to store. */
    private record PreparedStep(MacroStepType type, StepPresets presets, String json) { }

    @Autowired
    private MacroRepository macros;
    @Autowired
    private UserLandingMacroRepository landingMacros;
    @Autowired
    private MacroStepHandlers handlers;
    @Autowired
    private MacroPresetCodec codec;

    // ---------------------------------------------------------------- read

    @Transactional(readOnly = true)
    public List<Macro> findAll() {
        return macros.findAllByName();
    }

    @Transactional(readOnly = true)
    public Macro find(Long id) {
        return macros.findById(id).orElseThrow(() -> new MacroRequestException(MacroRequestException.Kind.NOT_FOUND, "macro.error.notFound"));
    }

    /** Every finding that makes the stored macro unusable (a referenced entity is gone, presets cannot be read, ...); empty = valid. */
    @Transactional(readOnly = true)
    public List<MacroIssue> validity(Macro macro) {
        List<MacroIssue> issues = new ArrayList<>();
        List<MacroStepType> earlier = new ArrayList<>();
        StepPresets assessmentPresets = null;
        for (MacroStep step : macro.getSteps()) {
            issues.addAll(checkStep(step.getPosition(), step.getType(), step.getPresetsJson(), earlier, assessmentPresets, null));
            earlier.add(step.getType());
            if (step.getType() == MacroStepType.CREATE_ASSESSMENT) {
                assessmentPresets = parseQuietly(step.getPresetsJson());
            }
        }
        return issues;
    }

    private StepPresets parseQuietly(String presetsJson) {
        try {
            return codec.parse(presetsJson);
        } catch (MacroPresetException e) {
            return null;
        }
    }

    /** Whether the current user may perform every step of the macro. */
    public boolean permitted(Macro macro) {
        for (MacroStep step : macro.getSteps()) {
            MacroStepHandler handler = handlers.get(step.getType());
            if (handler == null || !handler.isPermitted()) {
                return false;
            }
        }
        return !macro.getSteps().isEmpty();
    }

    /** The macros the current user may see and run, ordered by name (D4). */
    @Transactional(readOnly = true)
    public List<Macro> visibleForCurrentUser() {
        return macros.findAllByName().stream()
                .filter(m -> m.isActive() && permitted(m) && validity(m).isEmpty())
                .toList();
    }

    // ---------------------------------------------------------------- validation of an editor draft

    /** Findings of a draft (empty = it can be saved); {@code selfId} is the macro being edited, null for a new one. */
    @Transactional(readOnly = true)
    public List<MacroIssue> validate(MacroDraft draft, Long selfId) {
        List<MacroIssue> issues = new ArrayList<>();
        prepare(draft, selfId, issues);
        return issues;
    }

    private List<PreparedStep> prepare(MacroDraft draft, Long selfId, List<MacroIssue> issues) {
        String name = draft.name() == null ? "" : draft.name().trim();
        if (name.isEmpty()) {
            issues.add(MacroIssue.of("macro.validation.nameRequired"));
        } else if (name.length() > MAX_NAME) {
            issues.add(MacroIssue.of("macro.validation.nameTooLong", String.valueOf(MAX_NAME)));
        } else {
            macros.findByNameIgnoreCase(name).filter(other -> !other.getId().equals(selfId))
                    .ifPresent(other -> issues.add(MacroIssue.of("macro.validation.nameTaken")));
        }
        if (draft.description() != null && draft.description().length() > MAX_DESCRIPTION) {
            issues.add(MacroIssue.of("macro.validation.descriptionTooLong", String.valueOf(MAX_DESCRIPTION)));
        }
        if (draft.icon() != null && !draft.icon().isBlank() && !MacroIcons.ALLOWED.contains(draft.icon())) {
            issues.add(MacroIssue.of("macro.validation.iconUnknown"));
        }
        List<MacroDraft.StepDraft> steps = draft.steps() == null ? List.of() : draft.steps();
        if (steps.isEmpty()) {
            issues.add(MacroIssue.of("macro.validation.stepsRequired"));
        } else if (steps.size() > MAX_STEPS) {
            issues.add(MacroIssue.of("macro.validation.tooManySteps", String.valueOf(MAX_STEPS)));
        }
        List<PreparedStep> prepared = new ArrayList<>();
        List<MacroStepType> earlier = new ArrayList<>();
        StepPresets assessmentPresets = null;
        for (int i = 0; i < Math.min(steps.size(), MAX_STEPS); i++) {
            MacroDraft.StepDraft step = steps.get(i);
            int position = i + 1;
            MacroStepType type = null;
            try {
                type = step.type() == null ? null : MacroStepType.valueOf(step.type());
            } catch (IllegalArgumentException ignored) {
                // reported below
            }
            if (type == null || handlers.get(type) == null) {
                issues.add(new MacroIssue("macro.validation.stepTypeUnknown", position, null, List.of()));
                continue;
            }
            String json = step.presets() == null ? null : step.presets().toString();
            issues.addAll(checkStep(position, type, json, earlier, assessmentPresets, prepared));
            earlier.add(type);
            if (type == MacroStepType.CREATE_ASSESSMENT) {
                assessmentPresets = parseQuietly(json);
            }
        }
        return prepared;
    }

    /** Validates one step; a valid step is added to {@code out} (when given). */
    private List<MacroIssue> checkStep(int position, MacroStepType type, String presetsJson, List<MacroStepType> earlier,
                                       StepPresets assessmentPresets, List<PreparedStep> out) {
        MacroStepHandler handler = type == null ? null : handlers.get(type);
        if (handler == null) {
            return List.of(new MacroIssue("macro.validation.stepTypeUnknown", position, null, List.of()));
        }
        StepPresets presets;
        try {
            presets = codec.parse(presetsJson);
        } catch (MacroPresetException e) {
            return List.of(new MacroIssue(e.messageKey(), position, null, e.args()));
        }
        MacroIssues issues = new MacroIssues(position);
        handler.validatePresets(presets, earlier, issues);
        if (issues.isEmpty()) {
            handler.checkAssessmentStep(presets, assessmentPresets, issues);
        }
        if (issues.isEmpty() && out != null) {
            out.add(new PreparedStep(type, presets, codec.toJson(presets)));
        }
        return issues.all();
    }

    // ---------------------------------------------------------------- write

    @Transactional
    public Macro create(MacroDraft draft, User actor) {
        List<MacroIssue> issues = new ArrayList<>();
        List<PreparedStep> prepared = prepare(draft, null, issues);
        failOn(issues);
        Macro macro = new Macro();
        apply(macro, draft, prepared);
        LocalDateTime now = LocalDateTime.now();
        macro.setCreatedBy(actor);
        macro.setCreatedAt(now);
        macro.setModifiedBy(actor);
        macro.setModifiedAt(now);
        return macros.save(macro);
    }

    @Transactional
    public Macro update(Long id, MacroDraft draft, User actor) {
        Macro macro = find(id);
        List<MacroIssue> issues = new ArrayList<>();
        List<PreparedStep> prepared = prepare(draft, id, issues);
        failOn(issues);
        apply(macro, draft, prepared);
        macro.setModifiedBy(actor);
        macro.setModifiedAt(LocalDateTime.now());
        return macros.save(macro);
    }

    /** Deleting a macro removes it from every personal landing selection. */
    @Transactional
    public void delete(Long id) {
        Macro macro = find(id);
        landingMacros.deleteByMacroId(id);
        macros.delete(macro);
    }

    /** Called when a user is deleted: the personal selection goes, the audit references are cleared. */
    @Transactional
    public void onUserDeleted(Long userId) {
        landingMacros.deleteByUserId(userId);
        macros.clearCreatedBy(userId);
        macros.clearModifiedBy(userId);
    }

    private static void failOn(List<MacroIssue> issues) {
        if (!issues.isEmpty()) {
            throw new MacroRequestException(MacroRequestException.Kind.UNPROCESSABLE, "macro.error.invalidDefinition", issues);
        }
    }

    /** Copies the draft; existing step rows are reused by position, so reordering never violates the unique position. */
    private static void apply(Macro macro, MacroDraft draft, List<PreparedStep> prepared) {
        macro.setName(draft.name().trim());
        String description = draft.description() == null ? null : draft.description().trim();
        macro.setDescription(description == null || description.isEmpty() ? null : description);
        macro.setIcon(draft.icon() == null || draft.icon().isBlank() ? null : draft.icon());
        macro.setActive(draft.active());
        List<MacroStep> steps = macro.getSteps();
        for (int i = 0; i < prepared.size(); i++) {
            MacroStep step = i < steps.size() ? steps.get(i) : new MacroStep();
            step.setMacro(macro);
            step.setPosition(i + 1);
            step.setType(prepared.get(i).type());
            step.setSchemaVersion(prepared.get(i).presets().schemaVersion());
            step.setPresetsJson(prepared.get(i).json());
            if (i >= steps.size()) {
                steps.add(step);
            }
        }
        while (steps.size() > prepared.size()) {
            steps.remove(steps.size() - 1);
        }
    }
}
