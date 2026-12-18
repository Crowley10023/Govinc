package com.govinc.macro.step;

import com.govinc.assessment.Assessment;
import com.govinc.assessment.AssessmentCreationService;
import com.govinc.assessment.AssessmentRepository;
import com.govinc.assessment.ProtectionLevel;
import com.govinc.authorization.AuthorizationService;
import com.govinc.compliance.ComplianceCheck;
import com.govinc.compliance.ComplianceCheckRepository;
import com.govinc.macro.model.MacroStepType;
import com.govinc.macro.service.MacroLookupService;
import com.govinc.user.DirectoryUserProvisioningService;
import com.govinc.user.ExternalIntervieweeService;
import com.govinc.user.User;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * {@code CREATE_ASSESSMENT}: the fields of the create form. Creation goes through {@link AssessmentCreationService}
 * (the same service as {@code POST /assessment/create}), after the stricter checks a macro makes: required fields, the
 * compliance check belongs to the catalog, the predecessor is an assessment of the same catalog and organisation unit.
 */
@Component
public class CreateAssessmentStepHandler extends AbstractMacroStepHandler {

    static final String NAME = "name";
    static final String CATALOG = "catalog";
    static final String ORG_UNIT = "orgUnit";
    static final String COMPLIANCE_CHECK = "complianceCheck";
    static final String PREDECESSOR = "predecessor";
    static final String GUIDE = "guideVisibleInDirect";
    static final String ORG_SERVICES = "orgServices";
    static final String USERS = "users";
    public static final String INTERVIEWEES = "interviewees";
    static final String CONFIDENTIALITY = "confidentiality";
    static final String INTEGRITY = "integrity";
    static final String AVAILABILITY = "availability";
    /** The "not set" option of the CIA fields. */
    static final String LEVEL_NONE = "NONE";

    private static final String[] CIA_OPTIONS = { LEVEL_NONE, "LOW", "MEDIUM", "HIGH", "CRITICAL" };

    private static final List<MacroFieldDef> FIELDS = List.of(
            MacroFieldDef.text(NAME, true, true),
            MacroFieldDef.entity(CATALOG, MacroLookup.CATALOG, true),
            MacroFieldDef.entity(ORG_UNIT, MacroLookup.ORG_UNIT, true),
            MacroFieldDef.entity(COMPLIANCE_CHECK, MacroLookup.COMPLIANCE_CHECK, false, CATALOG),
            MacroFieldDef.entity(PREDECESSOR, MacroLookup.PREDECESSOR, false, CATALOG, ORG_UNIT),
            MacroFieldDef.bool(GUIDE),
            MacroFieldDef.entities(ORG_SERVICES, MacroLookup.ORG_SERVICE),
            MacroFieldDef.entities(USERS, MacroLookup.USER),
            MacroFieldDef.optionalRecipients(INTERVIEWEES),
            MacroFieldDef.optionalChoice(CONFIDENTIALITY, CIA_OPTIONS),
            MacroFieldDef.optionalChoice(INTEGRITY, CIA_OPTIONS),
            MacroFieldDef.optionalChoice(AVAILABILITY, CIA_OPTIONS));

    @Autowired
    private AuthorizationService authorization;
    @Autowired
    private AssessmentCreationService creationService;
    @Autowired
    private ComplianceCheckRepository complianceChecks;
    @Autowired
    private AssessmentRepository assessments;
    @Autowired
    private ExternalIntervieweeService externalInterviewees;
    @Autowired
    private DirectoryUserProvisioningService directoryUsers;

    @Override
    public MacroStepType type() {
        return MacroStepType.CREATE_ASSESSMENT;
    }

    @Override
    public List<MacroFieldDef> fields() {
        return FIELDS;
    }

    @Override
    public boolean isPermitted() {
        return authorization.canCreateAssessment();
    }

    /** The name is asked after the fields its placeholders use. */
    @Override
    public List<String> dependencies(MacroFieldDef field, StepPresets presets) {
        if (!NAME.equals(field.name())) {
            return field.dependsOn();
        }
        Set<String> used = MacroNamePlaceholders.used(presetText(presets, NAME));
        Set<String> dependencies = new LinkedHashSet<>();
        if (used.contains("catalog")) {
            dependencies.add(CATALOG);
        }
        if (used.contains("orgUnit")) {
            dependencies.add(ORG_UNIT);
        }
        return List.copyOf(dependencies);
    }

    private static String presetText(StepPresets presets, String field) {
        FieldPreset preset = presets.get(field);
        return preset != null && preset.hasValue() && preset.value().isTextual() ? preset.value().textValue() : null;
    }

    // ---------------------------------------------------------------- presets

    @Override
    protected void checkPresetValue(MacroFieldDef def, Object value, MacroIssues issues) {
        if (NAME.equals(def.name())) {
            Set<String> unknown = MacroNamePlaceholders.unknown((String) value);
            if (!unknown.isEmpty()) {
                issues.add("macro.validation.namePlaceholder", NAME, String.join(", ", unknown),
                        String.join(", ", MacroNamePlaceholders.NAMES.stream().map(n -> "{" + n + "}").toList()));
            }
        }
    }

    @Override
    protected void checkPresetRules(StepPresets presets, List<MacroStepType> earlier, MacroIssues issues) {
        requireFixed(presets, COMPLIANCE_CHECK, List.of(CATALOG), issues);
        requireFixed(presets, PREDECESSOR, List.of(CATALOG, ORG_UNIT), issues);
        Long catalogId = presetId(presets, CATALOG);
        Long checkId = presetId(presets, COMPLIANCE_CHECK);
        if (catalogId != null && checkId != null && !checkBelongsToCatalog(checkId, catalogId)) {
            issues.add("macro.validation.complianceCheckCatalog", COMPLIANCE_CHECK);
        }
        Long orgUnitId = presetId(presets, ORG_UNIT);
        Long predecessorId = presetId(presets, PREDECESSOR);
        if (catalogId != null && orgUnitId != null && predecessorId != null
                && !predecessorMatches(predecessorId, catalogId, orgUnitId)) {
            issues.add("macro.validation.predecessorMismatch", PREDECESSOR);
        }
    }

    /** A FIXED field that depends on other fields is only meaningful when those are FIXED too. */
    private void requireFixed(StepPresets presets, String field, List<String> dependencies, MacroIssues issues) {
        FieldPreset preset = presets.get(field);
        if (preset == null || preset.mode() != MacroFieldMode.FIXED || !preset.hasValue()) {
            return;
        }
        for (String dependency : dependencies) {
            FieldPreset other = presets.get(dependency);
            if (other == null || other.mode() != MacroFieldMode.FIXED) {
                issues.add("macro.validation.fixedNeedsFixed", field, fieldLabel(field), fieldLabel(dependency));
            }
        }
    }

    /** The id of an entity preset (FIXED or DEFAULT) when it is a valid reference; null otherwise. */
    private Long presetId(StepPresets presets, String field) {
        FieldPreset preset = presets.get(field);
        if (preset == null || preset.mode() == MacroFieldMode.ASK || !preset.hasValue()) {
            return null;
        }
        Object value = parseValue(field(field), preset.value(), new MacroIssues(0));
        return value instanceof Long id ? id : null;
    }

    // ---------------------------------------------------------------- answers

    @Override
    @SuppressWarnings("unchecked")
    protected void finish(Map<String, Object> values, RunContext context, MacroIssues issues) {
        Long catalogId = (Long) values.get(CATALOG);
        Long orgUnitId = (Long) values.get(ORG_UNIT);
        Long checkId = (Long) values.get(COMPLIANCE_CHECK);
        Long predecessorId = (Long) values.get(PREDECESSOR);
        if (checkId != null && !checkBelongsToCatalog(checkId, catalogId)) {
            issues.add("macro.validation.complianceCheckCatalog", COMPLIANCE_CHECK);
        }
        if (predecessorId != null) {
            if (!predecessorMatches(predecessorId, catalogId, orgUnitId)) {
                issues.add("macro.validation.predecessorMismatch", PREDECESSOR);
            } else if (!authorization.canAccessAssessment(predecessorId)) {
                issues.add("macro.validation.entityMissing", PREDECESSOR, fieldLabel(PREDECESSOR));
            }
        }
        String resolved = resolveName((String) values.get(NAME), catalogId, orgUnitId, context);
        if (resolved.isEmpty()) {
            issues.add("macro.validation.fieldRequired", NAME, fieldLabel(NAME));
        }
        values.put(NAME, resolved.isEmpty() ? null : resolved);
        MacroRecipients.Recipients interviewees = (MacroRecipients.Recipients) values.get(INTERVIEWEES);
        if (interviewees == null && context.assessmentIntervieweesRequired()) {
            issues.add("macro.validation.intervieweesRequired", INTERVIEWEES, fieldLabel(INTERVIEWEES));
        }
        context.setAssessmentInterviewees(interviewees);
    }

    private String resolveName(String template, Long catalogId, Long orgUnitId, RunContext context) {
        LocalDate today = context.today();
        Map<String, String> placeholders = new LinkedHashMap<>();
        placeholders.put("date", today.toString());
        placeholders.put("year", String.valueOf(today.getYear()));
        placeholders.put("month", String.format("%02d", today.getMonthValue()));
        placeholders.put("orgUnit", lookups.label(MacroLookup.ORG_UNIT, orgUnitId).orElse(""));
        placeholders.put("catalog", lookups.label(MacroLookup.CATALOG, catalogId).orElse(""));
        placeholders.put("user", context.actor() == null ? "" : MacroLookupService.displayName(context.actor()));
        String name = MacroNamePlaceholders.resolve(template, placeholders).trim();
        return name.length() > MAX_TEXT ? name.substring(0, MAX_TEXT).trim() : name;
    }

    /** The level of a CIA answer; null for "not set" or no answer. */
    private static ProtectionLevel level(Object value) {
        return value instanceof String text && !LEVEL_NONE.equals(text) ? ProtectionLevel.parse(text).orElse(null) : null;
    }

    private boolean checkBelongsToCatalog(Long checkId, Long catalogId) {
        ComplianceCheck check = complianceChecks.findById(checkId).orElse(null);
        return check != null && check.getSecurityCatalog() != null && check.getSecurityCatalog().getId().equals(catalogId);
    }

    private boolean predecessorMatches(Long predecessorId, Long catalogId, Long orgUnitId) {
        Assessment predecessor = assessments.findById(predecessorId).orElse(null);
        return predecessor != null
                && predecessor.getSecurityCatalog() != null && predecessor.getSecurityCatalog().getId().equals(catalogId)
                && predecessor.getOrgUnit() != null && predecessor.getOrgUnit().getId().equals(orgUnitId);
    }

    // ---------------------------------------------------------------- execution

    @Override
    @SuppressWarnings("unchecked")
    public StepResult execute(ResolvedStep step, RunContext context) {
        requirePermitted();
        Map<String, Object> values = step.values();
        MacroRecipients.Recipients interviewees = (MacroRecipients.Recipients) values.get(INTERVIEWEES);
        Set<Long> assignedUserIds = new LinkedHashSet<>();
        List<Long> configuredUsers = (List<Long>) values.get(USERS);
        if (configuredUsers != null) {
            assignedUserIds.addAll(configuredUsers);
        }
        Set<Long> intervieweeIds = new LinkedHashSet<>();
        if (interviewees != null) {
            intervieweeIds.addAll(interviewees.userIds());
            for (MacroRecipients.DirectoryUser directoryUser : interviewees.directoryUsers()) {
                User user = directoryUsers.resolveOrCreate(directoryUser.email(), directoryUser.givenName(),
                        directoryUser.surname(), directoryUser.displayName());
                assignedUserIds.add(user.getId());
                intervieweeIds.add(user.getId());
            }
        }
        AssessmentCreationService.Request request = new AssessmentCreationService.Request(
                (Long) values.get(CATALOG), (String) values.get(NAME), (Long) values.get(ORG_UNIT),
                new ArrayList<>(assignedUserIds), (List<Long>) values.get(ORG_SERVICES),
                (Long) values.get(PREDECESSOR), (Long) values.get(COMPLIANCE_CHECK),
                Boolean.TRUE.equals(values.get(GUIDE)),
                level(values.get(CONFIDENTIALITY)), level(values.get(INTEGRITY)), level(values.get(AVAILABILITY)),
                new ArrayList<>(intervieweeIds));
        Assessment assessment = creationService.create(request, context.actor())
                .orElseThrow(() -> new IllegalStateException("The security catalog does not exist"));
        if (interviewees != null && !interviewees.people().isEmpty()) {
            externalInterviewees.recordRecipients(assessment.getId(), interviewees.people().stream().map(MacroRecipients.Person::email).toList());
        }
        context.setLastAssessmentId(assessment.getId());
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("assessmentId", assessment.getId());
        data.put("name", assessment.getName());
        data.put("url", "/assessment/" + assessment.getId());
        return new StepResult(step.position(), type(), data);
    }
}
