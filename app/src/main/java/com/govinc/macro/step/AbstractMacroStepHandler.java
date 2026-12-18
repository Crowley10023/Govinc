package com.govinc.macro.step;

import com.fasterxml.jackson.databind.JsonNode;
import com.govinc.i18n.Messages;
import com.govinc.macro.model.MacroStepType;
import com.govinc.macro.service.MacroLookupService;
import com.govinc.macro.service.MacroRequestException;
import org.springframework.beans.factory.annotation.Autowired;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The generic part of a step handler: strict parsing of preset and answer values by field type, existence of the
 * referenced entities, the dependency order of the fields and the summary. A concrete handler declares its fields and
 * adds its own rules ({@link #checkPresetValue}, {@link #checkPresetRules}, {@link #finish}) and its execution.
 */
public abstract class AbstractMacroStepHandler implements MacroStepHandler {

    protected static final int MAX_TEXT = 255;
    protected static final int MAX_LIST = 200;

    @Autowired
    protected MacroLookupService lookups;
    @Autowired
    protected Messages msg;

    protected final String fieldLabel(String field) {
        return msg.get("macro.field." + type() + "." + field);
    }

    protected final MacroFieldDef field(String name) {
        return fields().stream().filter(f -> f.name().equals(name)).findFirst().orElseThrow();
    }

    /** Re-check of the right to perform the step, called by {@code execute} (the macro was checked before, D4). */
    protected final void requirePermitted() {
        if (!isPermitted()) {
            throw new MacroRequestException(MacroRequestException.Kind.FORBIDDEN, "macro.error.forbidden");
        }
    }

    @Override
    public List<String> dependencies(MacroFieldDef field, StepPresets presets) {
        return field.dependsOn();
    }

    @Override
    public final List<MacroFieldDef> orderedFields(StepPresets presets) {
        Set<String> names = new LinkedHashSet<>();
        fields().forEach(f -> names.add(f.name()));
        List<MacroFieldDef> remaining = new ArrayList<>(fields());
        List<MacroFieldDef> ordered = new ArrayList<>();
        Set<String> done = new LinkedHashSet<>();
        while (!remaining.isEmpty()) {
            MacroFieldDef next = null;
            for (MacroFieldDef candidate : remaining) {
                boolean ready = dependencies(candidate, presets).stream().allMatch(d -> done.contains(d) || !names.contains(d));
                if (ready) {
                    next = candidate;
                    break;
                }
            }
            if (next == null) {
                next = remaining.get(0);
            }
            remaining.remove(next);
            ordered.add(next);
            done.add(next.name());
        }
        return ordered;
    }

    // ---------------------------------------------------------------- presets

    @Override
    public final void validatePresets(StepPresets presets, List<MacroStepType> earlier, MacroIssues issues) {
        checkRequiredSteps(earlier, issues);
        Set<String> known = new LinkedHashSet<>();
        fields().forEach(f -> known.add(f.name()));
        for (String name : presets.fields().keySet()) {
            if (!known.contains(name)) {
                issues.add("macro.validation.fieldUnknown", name, name);
            }
        }
        for (MacroFieldDef def : fields()) {
            FieldPreset preset = presets.get(def.name());
            String label = fieldLabel(def.name());
            if (preset == null) {
                if (def.required()) {
                    issues.add("macro.validation.fieldRequired", def.name(), label);
                }
                continue;
            }
            if (preset.mode() == MacroFieldMode.ASK) {
                continue;
            }
            if (!def.modes().contains(preset.mode())) {
                issues.add("macro.validation.modeNotAllowed", def.name(), label);
                continue;
            }
            if (!preset.hasValue()) {
                // a FIXED optional field without value means "none"
                if (def.required() && def.type() == MacroFieldType.RECIPIENTS) {
                    continue;
                }
                if (def.required() || preset.mode() == MacroFieldMode.DEFAULT) {
                    issues.add("macro.validation.fieldValueRequired", def.name(), label);
                }
                continue;
            }
            int before = issues.all().size();
            Object value = parseValue(def, preset.value(), issues);
            if (issues.all().size() > before || value == null) {
                continue;
            }
            checkPresetValue(def, value, issues);
            checkExists(def, value, issues);
        }
        checkPresetRules(presets, earlier, issues);
    }

    private void checkRequiredSteps(List<MacroStepType> earlier, MacroIssues issues) {
        for (MacroStepType required : requires()) {
            if (!earlier.contains(required)) {
                issues.add("macro.validation.needsEarlierStep", null, msg.get("macro.step." + required));
            }
        }
    }

    /** Rules for one valid preset value (placeholders, ranges). */
    protected void checkPresetValue(MacroFieldDef def, Object value, MacroIssues issues) {
    }

    /** Rules across fields and steps of valid presets (dependent fields, earlier steps). */
    protected void checkPresetRules(StepPresets presets, List<MacroStepType> earlier, MacroIssues issues) {
    }

    // ---------------------------------------------------------------- answers

    @Override
    public final ResolvedStep resolve(int position, StepPresets presets, Map<String, JsonNode> answers, RunContext context,
                                      MacroIssues issues) {
        Set<String> known = new LinkedHashSet<>();
        fields().forEach(f -> known.add(f.name()));
        for (String name : answers.keySet()) {
            if (!known.contains(name)) {
                issues.add("macro.validation.fieldUnknown", name, name);
            }
        }
        Map<String, Object> values = new LinkedHashMap<>();
        Map<String, MacroFieldMode> modes = new LinkedHashMap<>();
        for (MacroFieldDef def : orderedFields(presets)) {
            FieldPreset preset = presets.get(def.name());
            MacroFieldMode mode = preset == null ? def.absentMode() : preset.mode();
            modes.put(def.name(), mode);
            JsonNode raw;
            JsonNode forced = rawOverride(def, preset, mode, answers, context);
            if (forced != null) {
                raw = forced;
            } else if (mode == MacroFieldMode.FIXED) {
                raw = preset == null ? null : preset.value();
            } else if (answers.containsKey(def.name())) {
                raw = answers.get(def.name());
            } else if (mode == MacroFieldMode.DEFAULT && defaultApplies(def, presets, values)) {
                raw = preset.value();
            } else {
                raw = null;
            }
            int before = issues.all().size();
            Object value = parseValue(def, raw, issues);
            boolean valid = issues.all().size() == before;
            if (valid && value == null && def.required()) {
                issues.add("macro.validation.fieldRequired", def.name(), fieldLabel(def.name()));
                valid = false;
            }
            if (valid && value != null) {
                valid = checkExists(def, value, issues);
            }
            values.put(def.name(), valid ? value : null);
        }
        if (issues.isEmpty()) {
            finish(values, context, issues);
        }
        List<ResolvedStep.SummaryEntry> summary = new ArrayList<>();
        for (MacroFieldDef def : fields()) {
            if (presets.get(def.name()) == null && def.absentMode() == MacroFieldMode.FIXED) {
                continue; // a field added after this macro was saved: empty, not asked and not shown
            }
            Object value = values.get(def.name());
            summary.add(new ResolvedStep.SummaryEntry(def.name(), fieldLabel(def.name()), modes.get(def.name()),
                    jsonFriendly(value), display(def, value)));
        }
        return new ResolvedStep(position, type(), values, summary);
    }

    /** A value the field takes from somewhere else than preset and answer (automatic recipients); null = no override. */
    protected JsonNode rawOverride(MacroFieldDef def, FieldPreset preset, MacroFieldMode mode, Map<String, JsonNode> answers,
                                   RunContext context) {
        return null;
    }

    private static Object jsonFriendly(Object value) {
        if (value instanceof MacroRecipients.Recipients recipients) {
            return recipients.toMap();
        }
        if (value instanceof EmailContent content) {
            return content.toMap();
        }
        return value;
    }

    /** Cross-field checks and final adjustments of the typed values (name placeholders, catalog dependent fields). */
    protected void finish(Map<String, Object> values, RunContext context, MacroIssues issues) {
    }

    /**
     * A DEFAULT value of a dependent field only applies while the fields it depends on still have their own preset
     * value; if the user chose another catalog, the default compliance check of the preset catalog is dropped.
     */
    private boolean defaultApplies(MacroFieldDef def, StepPresets presets, Map<String, Object> values) {
        for (String dependency : def.dependsOn()) {
            FieldPreset dependencyPreset = presets.get(dependency);
            MacroFieldDef dependencyDef = fields().stream().filter(f -> f.name().equals(dependency)).findFirst().orElse(null);
            if (dependencyDef == null) {
                continue;
            }
            if (dependencyPreset == null || !dependencyPreset.hasValue()) {
                return false;
            }
            Object presetValue = parseValue(dependencyDef, dependencyPreset.value(), new MacroIssues(0));
            if (presetValue == null || !presetValue.equals(values.get(dependency))) {
                return false;
            }
        }
        return true;
    }

    // ---------------------------------------------------------------- value parsing

    /** Typed value of a JSON value (String, Boolean, Integer, Long, List&lt;Long&gt;); null = none or invalid (then an issue is added). */
    protected final Object parseValue(MacroFieldDef def, JsonNode node, MacroIssues issues) {
        if (node == null || node.isNull()) {
            return null;
        }
        String label = fieldLabel(def.name());
        switch (def.type()) {
            case TEXT -> {
                if (!node.isTextual()) {
                    issues.add("macro.validation.fieldValueType", def.name(), label);
                    return null;
                }
                String text = node.textValue().trim();
                if (text.length() > MAX_TEXT) {
                    issues.add("macro.validation.textTooLong", def.name(), label, String.valueOf(MAX_TEXT));
                    return null;
                }
                return text.isEmpty() ? null : text;
            }
            case BOOLEAN -> {
                if (!node.isBoolean()) {
                    issues.add("macro.validation.fieldValueType", def.name(), label);
                    return null;
                }
                return node.booleanValue();
            }
            case INTEGER -> {
                if (!node.isIntegralNumber() || !node.canConvertToInt()) {
                    issues.add("macro.validation.fieldValueType", def.name(), label);
                    return null;
                }
                return node.intValue();
            }
            case ENTITY -> {
                Long id = parseId(node);
                if (id == null) {
                    issues.add("macro.validation.fieldValueType", def.name(), label);
                }
                return id;
            }
            case ENTITY_LIST -> {
                if (!node.isArray()) {
                    issues.add("macro.validation.fieldValueType", def.name(), label);
                    return null;
                }
                if (node.size() > MAX_LIST) {
                    issues.add("macro.validation.fieldTooMany", def.name(), label, String.valueOf(MAX_LIST));
                    return null;
                }
                Set<Long> ids = new LinkedHashSet<>();
                for (JsonNode element : node) {
                    Long id = parseId(element);
                    if (id == null) {
                        issues.add("macro.validation.fieldValueType", def.name(), label);
                        return null;
                    }
                    ids.add(id);
                }
                return ids.isEmpty() ? null : new ArrayList<>(ids);
            }
            case CHOICE -> {
                if (!node.isTextual() || !def.options().contains(node.textValue())) {
                    issues.add("macro.validation.choiceInvalid", def.name(), label);
                    return null;
                }
                return node.textValue();
            }
            case RECIPIENTS -> {
                try {
                    MacroRecipients.Recipients recipients = MacroRecipients.parse(node);
                    return recipients.isEmpty() ? null : recipients;
                } catch (MacroPresetException e) {
                    issues.add(e.messageKey(), def.name(), e.args().toArray(String[]::new));
                    return null;
                }
            }
            case EMAIL_CONTENT -> {
                try {
                    return EmailContent.parse(node);
                } catch (MacroPresetException e) {
                    issues.add(e.messageKey(), def.name(), e.args().toArray(String[]::new));
                    return null;
                }
            }
            default -> {
                return null;
            }
        }
    }

    private static Long parseId(JsonNode node) {
        if (node.isIntegralNumber() && node.canConvertToLong()) {
            return node.longValue() > 0 ? node.longValue() : null;
        }
        if (node.isTextual() && node.textValue().matches("\\d{1,18}")) {
            long id = Long.parseLong(node.textValue());
            return id > 0 ? id : null;
        }
        return null;
    }

    /** Adds {@code entityMissing} for every referenced entity that does not exist (any more); true when all exist. */
    @SuppressWarnings("unchecked")
    private boolean checkExists(MacroFieldDef def, Object value, MacroIssues issues) {
        if (value instanceof MacroRecipients.Recipients recipients) {
            for (Long id : recipients.userIds()) {
                if (!lookups.exists(MacroLookup.USER, id)) {
                    issues.add("macro.validation.entityMissing", def.name(), fieldLabel(def.name()));
                    return false;
                }
            }
            return true;
        }
        if (def.lookup() == null) {
            return true;
        }
        List<Long> ids = def.type() == MacroFieldType.ENTITY_LIST ? (List<Long>) value : List.of((Long) value);
        for (Long id : ids) {
            if (!lookups.exists(def.lookup(), id)) {
                issues.add("macro.validation.entityMissing", def.name(), fieldLabel(def.name()));
                return false;
            }
        }
        return true;
    }

    @SuppressWarnings("unchecked")
    private Object display(MacroFieldDef def, Object value) {
        if (value == null) {
            return null;
        }
        if (value instanceof MacroRecipients.Recipients recipients) {
            List<String> names = new ArrayList<>();
            for (Long id : recipients.userIds()) {
                names.add(lookups.label(MacroLookup.USER, id).orElse("#" + id));
            }
            recipients.people().forEach(person -> names.add(person.name() == null ? person.email() : person.name() + " <" + person.email() + ">"));
            recipients.directoryUsers().forEach(user -> {
                String name = user.displayName();
                if (name == null || name.isBlank()) {
                    name = java.util.stream.Stream.of(user.givenName(), user.surname())
                            .filter(part -> part != null && !part.isBlank()).collect(java.util.stream.Collectors.joining(" "));
                }
                names.add(name.isBlank() ? user.email() : name + " <" + user.email() + ">");
            });
            return names;
        }
        if (value instanceof EmailContent content) {
            if (content.source() == EmailContent.Source.AI) {
                return msg.get("macro.display.contentAi", content.subject() == null ? "\u2014" : content.subject());
            }
            return msg.get("macro.display.contentUser", content.subject() == null ? "\u2014" : content.subject());
        }
        if (def.type() == MacroFieldType.CHOICE) {
            return msg.get("macro.option." + type() + "." + def.name() + "." + value);
        }
        if (def.lookup() == null) {
            return value;
        }
        if (def.type() == MacroFieldType.ENTITY_LIST) {
            List<String> labels = new ArrayList<>();
            for (Long id : (List<Long>) value) {
                labels.add(lookups.label(def.lookup(), id).orElse("#" + id));
            }
            return labels;
        }
        return lookups.label(def.lookup(), (Long) value).orElse("#" + value);
    }
}
