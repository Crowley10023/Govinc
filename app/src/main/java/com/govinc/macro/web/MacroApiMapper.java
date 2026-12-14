package com.govinc.macro.web;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.govinc.i18n.Messages;
import com.govinc.macro.model.Macro;
import com.govinc.macro.model.MacroStep;
import com.govinc.macro.model.MacroStepType;
import com.govinc.macro.service.LandingMacroService;
import com.govinc.macro.service.MacroEmailService;
import com.govinc.macro.service.MacroLookupService;
import com.govinc.macro.service.MacroRunService;
import com.govinc.macro.service.MacroService;
import com.govinc.macro.step.EmailContent;
import com.govinc.macro.step.CreateAssessmentStepHandler;
import com.govinc.macro.step.FieldPreset;
import com.govinc.macro.step.MacroFieldDef;
import com.govinc.macro.step.MacroFieldMode;
import com.govinc.macro.step.MacroFieldType;
import com.govinc.macro.step.MacroIcons;
import com.govinc.macro.step.MacroIssue;
import com.govinc.macro.step.MacroLookup;
import com.govinc.macro.step.MacroNamePlaceholders;
import com.govinc.macro.step.MacroPresetCodec;
import com.govinc.macro.step.MacroPresetException;
import com.govinc.macro.step.MacroRecipients;
import com.govinc.macro.step.MacroStepHandler;
import com.govinc.macro.step.MacroStepHandlers;
import com.govinc.macro.step.ResolvedStep;
import com.govinc.macro.step.StepPresets;
import com.govinc.macro.step.StepResult;
import com.govinc.user.User;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** The JSON shapes of the macro API, with texts in the language of the request. */
@Component
public class MacroApiMapper {

    @Autowired
    private Messages msg;
    @Autowired
    private MacroStepHandlers handlers;
    @Autowired
    private MacroLookupService lookups;
    @Autowired
    private MacroPresetCodec codec;
    @Autowired
    private ObjectMapper objectMapper;

    // ---------------------------------------------------------------- findings

    public String stepTypeLabel(String type) {
        return msg.get("macro.step." + type);
    }

    public Map<String, Object> issue(MacroIssue issue) {
        Map<String, Object> json = new LinkedHashMap<>();
        json.put("key", issue.key());
        json.put("step", issue.step());
        json.put("field", issue.field());
        json.put("args", issue.args());
        json.put("message", msg.getOrDefault(issue.key(), issue.key(), issue.args().toArray()));
        return json;
    }

    public List<Map<String, Object>> issues(List<MacroIssue> issues) {
        return issues.stream().map(this::issue).toList();
    }

    // ---------------------------------------------------------------- macros

    private Map<String, Object> stepHeader(MacroStep step) {
        Map<String, Object> json = new LinkedHashMap<>();
        json.put("position", step.getPosition());
        json.put("type", step.getType().name());
        json.put("typeLabel", stepTypeLabel(step.getType().name()));
        return json;
    }

    /** What a user sees of a macro: tile data of the landing page and the list of runnable macros. */
    public Map<String, Object> tile(Macro macro) {
        Map<String, Object> json = new LinkedHashMap<>();
        json.put("id", macro.getId());
        json.put("name", macro.getName());
        json.put("description", macro.getDescription());
        json.put("icon", macro.getIcon());
        json.put("stepCount", macro.getSteps().size());
        json.put("steps", macro.getSteps().stream().map(this::stepHeader).toList());
        return json;
    }

    /** List entry for managers: tile data plus state, validity (with the reasons) and audit data. */
    public Map<String, Object> managerSummary(Macro macro, List<MacroIssue> validity) {
        Map<String, Object> json = tile(macro);
        json.put("active", macro.isActive());
        json.put("valid", validity.isEmpty());
        json.put("issues", issues(validity));
        json.put("createdAt", macro.getCreatedAt());
        json.put("createdBy", name(macro.getCreatedBy()));
        json.put("modifiedAt", macro.getModifiedAt());
        json.put("modifiedBy", name(macro.getModifiedBy()));
        return json;
    }

    /** Full macro for the editor: the steps carry their presets and the labels of the referenced entities. */
    public Map<String, Object> detail(Macro macro, List<MacroIssue> validity) {
        Map<String, Object> json = managerSummary(macro, validity);
        List<Map<String, Object>> steps = new ArrayList<>();
        for (MacroStep step : macro.getSteps()) {
            Map<String, Object> stepJson = stepHeader(step);
            JsonNode presets = readTree(step.getPresetsJson());
            stepJson.put("presets", presets);
            Map<String, Object> labels = new LinkedHashMap<>();
            MacroStepHandler handler = handlers.get(step.getType());
            if (handler != null && presets != null) {
                for (MacroFieldDef def : handler.fields()) {
                    Map<String, String> fieldLabels = labels(def, presets.path("fields").path(def.name()).get("value"));
                    if (fieldLabels != null) {
                        labels.put(def.name(), fieldLabels);
                    }
                }
            }
            stepJson.put("labels", labels);
            steps.add(stepJson);
        }
        json.put("steps", steps);
        return json;
    }

    /** User id to name (null = the user no longer exists) for the registered recipients. */
    private Map<String, String> userLabels(MacroRecipients.Recipients recipients) {
        Map<String, String> labels = new LinkedHashMap<>();
        for (Long id : recipients.userIds()) {
            labels.put(String.valueOf(id), lookups.label(MacroLookup.USER, id).orElse(null));
        }
        return labels;
    }

    private JsonNode readTree(String json) {
        try {
            return json == null ? null : objectMapper.readTree(json);
        } catch (Exception e) {
            return null;
        }
    }

    /** Entity id to label (null label = the entity no longer exists); null for fields without entities. */
    private Map<String, String> labels(MacroFieldDef def, JsonNode value) {
        if (def.type() == MacroFieldType.RECIPIENTS) {
            try {
                return value == null || value.isNull() ? null : userLabels(MacroRecipients.parse(value));
            } catch (MacroPresetException e) {
                return null;
            }
        }
        if (def.lookup() == null || value == null || value.isNull()) {
            return null;
        }
        Map<String, String> labels = new LinkedHashMap<>();
        if (value.isArray()) {
            value.forEach(element -> addLabel(def, element, labels));
        } else {
            addLabel(def, value, labels);
        }
        return labels;
    }

    private void addLabel(MacroFieldDef def, JsonNode id, Map<String, String> labels) {
        if (id.isIntegralNumber()) {
            labels.put(String.valueOf(id.longValue()), lookups.label(def.lookup(), id.longValue()).orElse(null));
        }
    }

    private static String name(User user) {
        return user == null ? null : MacroLookupService.displayName(user);
    }

    // ---------------------------------------------------------------- meta data for the editor

    public Map<String, Object> meta() {
        Map<String, Object> json = new LinkedHashMap<>();
        Map<String, Object> limits = new LinkedHashMap<>();
        limits.put("maxSteps", MacroService.MAX_STEPS);
        limits.put("maxNameLength", MacroService.MAX_NAME);
        limits.put("maxDescriptionLength", MacroService.MAX_DESCRIPTION);
        limits.put("maxPresetBytes", MacroPresetCodec.MAX_BYTES);
        limits.put("maxTextLength", 255);
        limits.put("maxListEntries", 200);
        limits.put("maxInterviewees", MacroRecipients.MAX_ENTRIES);
        limits.put("maxEmailSubjectLength", EmailContent.MAX_SUBJECT);
        limits.put("maxEmailBodyLength", EmailContent.MAX_BODY);
        limits.put("maxPersonNameLength", MacroRecipients.MAX_NAME);
        json.put("limits", limits);
        json.put("presetSchemaVersion", MacroPresetCodec.SCHEMA_VERSION);
        json.put("modes", Arrays.stream(MacroFieldMode.values()).map(Enum::name).toList());
        json.put("icons", MacroIcons.ALLOWED);
        json.put("placeholders", MacroNamePlaceholders.NAMES.stream().map(n -> "{" + n + "}").toList());
        json.put("emailPlaceholders", MacroEmailService.PLACEHOLDERS.stream().map(n -> "{" + n + "}").toList());
        List<Map<String, Object>> types = new ArrayList<>();
        for (MacroStepType type : MacroStepType.values()) {
            MacroStepHandler handler = handlers.get(type);
            if (handler == null) {
                continue;
            }
            Map<String, Object> typeJson = new LinkedHashMap<>();
            typeJson.put("type", type.name());
            typeJson.put("label", stepTypeLabel(type.name()));
            typeJson.put("permitted", handler.isPermitted());
            typeJson.put("requires", handler.requires().stream().map(Enum::name).toList());
            typeJson.put("fields", handler.fields().stream().map(def -> fieldInfo(type, def, null)).toList());
            types.add(typeJson);
        }
        json.put("stepTypes", types);
        return json;
    }

    private Map<String, Object> fieldInfo(MacroStepType type, MacroFieldDef def, StepPresets presets) {
        Map<String, Object> json = new LinkedHashMap<>();
        json.put("field", def.name());
        json.put("label", msg.get("macro.field." + type + "." + def.name()));
        json.put("kind", def.type().name());
        json.put("lookup", def.lookup() == null ? null : def.lookup().path());
        json.put("required", def.required());
        json.put("dependsOn", presets == null ? def.dependsOn() : handlers.get(type).dependencies(def, presets));
        json.put("placeholders", def.placeholders());
        json.put("modes", def.modes().stream().map(Enum::name).toList());
        json.put("absentMode", def.absentMode().name());
        json.put("options", def.options().stream().map(option -> {
            Map<String, Object> entry = new LinkedHashMap<>();
            entry.put("value", option);
            entry.put("label", msg.get("macro.option." + type + "." + def.name() + "." + option));
            return entry;
        }).toList());
        return json;
    }

    // ---------------------------------------------------------------- wizard

    /** The questions (fields asked, in order) and the fixed values of every step. */
    public Map<String, Object> wizard(Macro macro) {
        Map<String, Object> json = new LinkedHashMap<>();
        Map<String, Object> macroJson = new LinkedHashMap<>();
        macroJson.put("id", macro.getId());
        macroJson.put("name", macro.getName());
        macroJson.put("description", macro.getDescription());
        macroJson.put("icon", macro.getIcon());
        json.put("macro", macroJson);
        json.put("steps", macro.getSteps().stream().map(this::stepHeader).toList());
        List<Map<String, Object>> questions = new ArrayList<>();
        List<Map<String, Object>> fixed = new ArrayList<>();
        boolean intervieweesNeeded = macro.getSteps().stream()
                .anyMatch(s -> handlers.get(s.getType()).needsAssessmentInterviewees(codec.parse(s.getPresetsJson())));
        for (MacroStep step : macro.getSteps()) {
            MacroStepHandler handler = handlers.get(step.getType());
            StepPresets presets = codec.parse(step.getPresetsJson());
            for (MacroFieldDef def : handler.orderedFields(presets)) {
                FieldPreset preset = presets.get(def.name());
                if (preset == null && def.absentMode() == MacroFieldMode.FIXED) {
                    continue; // a field added after this macro was saved: empty, not asked and not shown
                }
                MacroFieldMode mode = preset == null ? def.absentMode() : preset.mode();
                Map<String, Object> field = fieldInfo(step.getType(), def, presets);
                field.put("step", step.getPosition());
                field.put("type", step.getType().name());
                field.put("mode", mode.name());
                JsonNode value = preset == null || !preset.hasValue() ? null : preset.value();
                boolean mailRecipients = step.getType() == MacroStepType.SEND_EMAIL && def.type() == MacroFieldType.RECIPIENTS;
                if (intervieweesNeeded && step.getType() == MacroStepType.CREATE_ASSESSMENT
                        && CreateAssessmentStepHandler.INTERVIEWEES.equals(def.name())) {
                    field.put("required", true);
                }
                if (mode == MacroFieldMode.FIXED && !handler.askedWhenFixed(def, preset)) {
                    // automatic recipients are the interviewees of the create step; the wizard takes them from there
                    JsonNode fixedValue = mailRecipients ? null : value;
                    field.put("value", fixedValue);
                    field.put("labels", labels(def, fixedValue));
                    fixed.add(field);
                } else if (mailRecipients) {
                    field.put("default", null);
                    field.put("defaultLabels", null);
                    questions.add(field);
                } else {
                    boolean prefilled = mode != MacroFieldMode.ASK;
                    field.put("default", prefilled ? value : null);
                    field.put("defaultLabels", prefilled ? labels(def, value) : null);
                    questions.add(field);
                }
            }
        }
        json.put("questions", questions);
        json.put("fixed", fixed);
        return json;
    }

    /** Result of checking the answers: the findings and, per step, every value as it will be used. */
    public Map<String, Object> preview(MacroRunService.Plan plan) {
        Map<String, Object> json = new LinkedHashMap<>();
        json.put("valid", plan.issues().isEmpty());
        json.put("issues", issues(plan.issues()));
        List<Map<String, Object>> steps = new ArrayList<>();
        for (ResolvedStep step : plan.steps()) {
            Map<String, Object> stepJson = new LinkedHashMap<>();
            stepJson.put("position", step.position());
            stepJson.put("type", step.type().name());
            stepJson.put("typeLabel", stepTypeLabel(step.type().name()));
            stepJson.put("values", step.summary().stream().map(entry -> {
                Map<String, Object> value = new LinkedHashMap<>();
                value.put("field", entry.field());
                value.put("label", entry.label());
                value.put("mode", entry.mode().name());
                value.put("value", entry.value());
                value.put("display", entry.display());
                return value;
            }).toList());
            steps.add(stepJson);
        }
        json.put("steps", steps);
        return json;
    }

    public Map<String, Object> result(Macro macro, List<StepResult> results) {
        Map<String, Object> json = new LinkedHashMap<>();
        json.put("macroId", macro.getId());
        json.put("name", macro.getName());
        json.put("steps", results.stream().map(result -> {
            Map<String, Object> step = new LinkedHashMap<>();
            step.put("position", result.position());
            step.put("type", result.type().name());
            step.put("typeLabel", stepTypeLabel(result.type().name()));
            step.put("data", result.data());
            return step;
        }).toList());
        return json;
    }

    // ---------------------------------------------------------------- landing selection

    public Map<String, Object> landing(LandingMacroService.Landing landing) {
        Map<String, Object> json = new LinkedHashMap<>();
        json.put("customised", landing.customised());
        json.put("newCount", landing.newCount());
        json.put("landing", landing.landing().stream().map(this::tile).toList());
        json.put("macros", landing.dialog().stream().map(entry -> {
            Map<String, Object> macro = tile(entry.macro());
            macro.put("selected", entry.selected());
            macro.put("isNew", entry.isNew());
            return macro;
        }).toList());
        return json;
    }
}
