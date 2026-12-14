package com.govinc;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.govinc.assessment.Assessment;
import com.govinc.assessment.AssessmentRepository;
import com.govinc.assessment.ProtectionLevel;
import com.govinc.catalog.SecurityCatalog;
import com.govinc.catalog.SecurityCatalogRepository;
import com.govinc.macro.model.Macro;
import com.govinc.macro.service.MacroDraft;
import com.govinc.macro.step.MacroIssue;
import com.govinc.macro.service.MacroRequestException;
import com.govinc.macro.service.MacroRunService;
import com.govinc.macro.service.MacroService;
import com.govinc.macro.step.StepResult;
import com.govinc.organization.OrgUnit;
import com.govinc.organization.OrgUnitRepository;
import com.govinc.process.definition.graph.ConditionField;
import com.govinc.process.definition.graph.GraphNode;
import com.govinc.process.definition.graph.NodeKind;
import com.govinc.process.engine.ConditionEvaluator;
import com.govinc.process.entity.ProcessContext;
import com.govinc.user.Role;
import com.govinc.user.User;
import com.govinc.user.UserRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * CR-008 point 3: the CIA presets of the macro step CREATE_ASSESSMENT (FIXED / DEFAULT / ASK) and the process condition fields
 * {@code assessment.criticality} and the three levels.
 */
@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:cr008_cia_macro;DB_CLOSE_DELAY=-1;DB_CLOSE_ON_EXIT=false;NON_KEYWORDS=USER,VALUE")
@ActiveProfiles("test")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class CiaMacroAndProcessTest {

    @Autowired private ObjectMapper mapper;
    @Autowired private MacroService macroService;
    @Autowired private MacroRunService runService;
    @Autowired private AssessmentRepository assessments;
    @Autowired private SecurityCatalogRepository catalogs;
    @Autowired private OrgUnitRepository orgUnits;
    @Autowired private UserRepository users;

    private User ism;
    private Long ciaCatalogId;
    private Long plainCatalogId;
    private Long unitId;

    @BeforeAll
    void setUp() {
        ism = new User("cm-ism", "Tester", "cm-ism@local");
        ism.setRole(Role.INFORMATION_SECURITY_MANAGER);
        ism = users.save(ism);
        SecurityCatalog cia = new SecurityCatalog();
        cia.setName("CM CIA catalog");
        cia.setCiaEnabled(true);
        ciaCatalogId = catalogs.save(cia).getId();
        SecurityCatalog plain = new SecurityCatalog();
        plain.setName("CM plain catalog");
        plainCatalogId = catalogs.save(plain).getId();
        OrgUnit unit = new OrgUnit();
        unit.setName("CM Unit");
        unitId = orgUnits.save(unit).getId();
    }

    private void asIsm() {
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(new MockHttpServletRequest()));
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken("cm-ism", "n/a",
                List.of(new SimpleGrantedAuthority("ROLE_INFORMATION_SECURITY_MANAGER"))));
    }

    @AfterEach
    void clean() {
        SecurityContextHolder.clearContext();
    }

    private ObjectNode field(String mode, Object value) {
        ObjectNode node = mapper.createObjectNode();
        node.put("mode", mode);
        if (value != null) {
            node.set("value", mapper.valueToTree(value));
        }
        return node;
    }

    private ObjectNode presets(Object... namesAndFields) {
        ObjectNode root = mapper.createObjectNode();
        root.put("schemaVersion", 1);
        ObjectNode fields = root.putObject("fields");
        for (int i = 0; i < namesAndFields.length; i += 2) {
            fields.set((String) namesAndFields[i], (ObjectNode) namesAndFields[i + 1]);
        }
        return root;
    }

    private MacroDraft draft(Object... namesAndFields) {
        return new MacroDraft("CIA macro " + System.nanoTime(), null, null, true,
                List.of(new MacroDraft.StepDraft("CREATE_ASSESSMENT", presets(namesAndFields))));
    }

    private Assessment runAndLoad(Macro macro, Map<Integer, Map<String, JsonNode>> answers) {
        asIsm();
        List<StepResult> results = runService.run(macro.getId(), answers);
        Long id = ((Number) results.get(0).data().get("assessmentId")).longValue();
        return assessments.findById(id).orElseThrow();
    }

    // ---------------------------------------------------------------- macro presets

    @Test
    void fixedDefaultAndAskPresetsSetTheLevelsOfAnAssessmentOfACiaCatalog() {
        Macro macro = macroService.create(draft("name", field("FIXED", "CM assessment"), "catalog", field("FIXED", ciaCatalogId),
                "orgUnit", field("FIXED", unitId), "confidentiality", field("FIXED", "HIGH"),
                "integrity", field("DEFAULT", "MEDIUM"), "availability", field("ASK", null)), ism);

        Assessment assessment = runAndLoad(macro, Map.of(1, Map.of("availability", mapper.valueToTree("CRITICAL"))));
        assertThat(assessment.getConfidentiality()).isEqualTo(ProtectionLevel.HIGH);
        assertThat(assessment.getIntegrity()).as("the default applies when nothing else is answered").isEqualTo(ProtectionLevel.MEDIUM);
        assertThat(assessment.getAvailability()).isEqualTo(ProtectionLevel.CRITICAL);
        assertThat(assessment.getCriticality()).isEqualTo(ProtectionLevel.CRITICAL);

        Assessment overridden = runAndLoad(macro, Map.of(1, Map.of("availability", mapper.valueToTree("NONE"), "integrity", mapper.valueToTree("LOW"))));
        assertThat(overridden.getIntegrity()).isEqualTo(ProtectionLevel.LOW);
        assertThat(overridden.getAvailability()).as("NONE = not set").isNull();
    }

    @Test
    void theLevelsAreIgnoredForACatalogWithoutCiaAndAnUnsetFieldStaysEmpty() {
        Macro macro = macroService.create(draft("name", field("FIXED", "CM plain"), "catalog", field("FIXED", plainCatalogId),
                "orgUnit", field("FIXED", unitId), "confidentiality", field("FIXED", "HIGH")), ism);
        Assessment assessment = runAndLoad(macro, Map.of());
        assertThat(assessment.getConfidentiality()).isNull();

        Macro cia = macroService.create(draft("name", field("FIXED", "CM unset"), "catalog", field("FIXED", ciaCatalogId),
                "orgUnit", field("FIXED", unitId)), ism);
        Assessment unset = runAndLoad(cia, Map.of());
        assertThat(unset.getConfidentiality()).isNull();
        assertThat(unset.getCriticality()).isNull();
    }

    @Test
    void macrosWithoutThePresetsKeepTheirWizardAndAnAskPresetAddsTheQuestion() {
        asIsm();
        Macro old = macroService.create(draft("name", field("FIXED", "CM old"), "catalog", field("FIXED", ciaCatalogId),
                "orgUnit", field("FIXED", unitId)), ism);
        MacroRunService.Plan plan = runService.preview(old.getId(), Map.of());
        assertThat(plan.issues()).isEmpty();
        assertThat(plan.steps().get(0).summary()).extracting(e -> e.field())
                .as("fields added later are neither asked nor shown for an old macro")
                .doesNotContain("confidentiality", "integrity", "availability");

        Macro asking = macroService.create(draft("name", field("FIXED", "CM ask"), "catalog", field("FIXED", ciaCatalogId),
                "orgUnit", field("FIXED", unitId), "integrity", field("ASK", null)), ism);
        MacroRunService.Plan askPlan = runService.preview(asking.getId(), Map.of());
        assertThat(askPlan.steps().get(0).summary()).filteredOn(e -> e.field().equals("integrity"))
                .singleElement().satisfies(e -> assertThat(e.mode().name()).isEqualTo("ASK"));
    }

    @Test
    void anUnknownLevelIsAValidationIssue() {
        List<MacroIssue> issues = macroService.validate(draft("name", field("FIXED", "x"), "catalog", field("FIXED", ciaCatalogId),
                "orgUnit", field("FIXED", unitId), "integrity", field("FIXED", "EXTREME")), null);
        assertThat(issues).extracting(MacroIssue::key).contains("macro.validation.choiceInvalid");

        asIsm();
        Macro macro = macroService.create(draft("name", field("FIXED", "x"), "catalog", field("FIXED", ciaCatalogId),
                "orgUnit", field("FIXED", unitId), "availability", field("ASK", null)), ism);
        try {
            runService.run(macro.getId(), Map.of(1, Map.of("availability", mapper.valueToTree("EXTREME"))));
            throw new AssertionError("the run must be rejected");
        } catch (MacroRequestException expected) {
            assertThat(expected.kind()).isNotNull();
        }
    }

    // ---------------------------------------------------------------- process conditions

    private boolean evaluate(Assessment assessment, String field, String operator, Object value) {
        GraphNode node = new GraphNode("c", NodeKind.CONDITION, "condition", 0, 0,
                Map.of("combinator", "AND", "rules", List.of(Map.of("field", field, "operator", operator, "value", value))));
        return new ConditionEvaluator().evaluate(node, new ProcessContext(assessment, null, null), java.time.LocalDate.now());
    }

    private Assessment assessment(boolean ciaCatalog, ProtectionLevel c, ProtectionLevel i, ProtectionLevel a) {
        SecurityCatalog catalog = new SecurityCatalog();
        catalog.setCiaEnabled(ciaCatalog);
        Assessment assessment = new Assessment();
        assessment.setSecurityCatalog(catalog);
        assessment.setConfidentiality(c);
        assessment.setIntegrity(i);
        assessment.setAvailability(a);
        return assessment;
    }

    @Test
    void conditionsTestTheCriticalityAndTheThreeLevels() {
        Assessment assessment = assessment(true, ProtectionLevel.HIGH, ProtectionLevel.LOW, null);
        assertThat(evaluate(assessment, "assessment.criticality", "EQ", "HIGH")).isTrue();
        assertThat(evaluate(assessment, "assessment.criticality", "EQ", "CRITICAL")).isFalse();
        assertThat(evaluate(assessment, "assessment.criticality", "IN", List.of("HIGH", "CRITICAL"))).isTrue();
        assertThat(evaluate(assessment, "assessment.criticality", "NOT_IN", List.of("HIGH", "CRITICAL"))).isFalse();
        assertThat(evaluate(assessment, "assessment.confidentiality", "EQ", "HIGH")).isTrue();
        assertThat(evaluate(assessment, "assessment.integrity", "NE", "HIGH")).isTrue();
        assertThat(evaluate(assessment, "assessment.availability", "EQ", "LOW")).as("a level that is not set never matches").isFalse();
        assertThat(evaluate(assessment, "assessment.availability", "NE", "LOW")).as("not set is not a value, the rule is false").isFalse();

        Assessment hidden = assessment(false, ProtectionLevel.CRITICAL, null, null);
        assertThat(evaluate(hidden, "assessment.criticality", "EQ", "CRITICAL")).as("catalog without CIA").isFalse();
        assertThat(evaluate(assessment(true, null, null, null), "assessment.criticality", "EQ", "LOW")).isFalse();
    }

    @Test
    void theConditionFieldsAreKnownAndOnlyAcceptProtectionLevels() {
        for (String path : List.of("assessment.criticality", "assessment.confidentiality", "assessment.integrity", "assessment.availability")) {
            ConditionField field = ConditionField.byPath(path).orElseThrow();
            assertThat(field.kind()).isEqualTo(ConditionField.Kind.PROTECTION_LEVEL);
            assertThat(field.acceptsValue("CRITICAL")).isTrue();
            assertThat(field.acceptsValue("EXTREME")).isFalse();
            assertThat(field.acceptsValue("")).isFalse();
            assertThat(field.operators()).extracting(Enum::name).containsExactlyInAnyOrder("EQ", "NE", "IN", "NOT_IN");
        }
    }
}
