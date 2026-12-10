package com.govinc.macro;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.govinc.assessment.Assessment;
import com.govinc.assessment.AssessmentCreationService;
import com.govinc.assessment.AssessmentDirectUrlService;
import com.govinc.assessment.AssessmentRepository;
import com.govinc.assessment.AssessmentStatus;
import com.govinc.authorization.AuthorizationService;
import com.govinc.catalog.SecurityCatalog;
import com.govinc.catalog.SecurityCatalogRepository;
import com.govinc.compliance.ComplianceCheck;
import com.govinc.compliance.ComplianceCheckRepository;
import com.govinc.macro.model.Macro;
import com.govinc.macro.model.MacroRepository;
import com.govinc.macro.model.MacroStepType;
import com.govinc.macro.model.UserLandingMacroRepository;
import com.govinc.macro.service.LandingMacroService;
import com.govinc.macro.service.MacroDraft;
import com.govinc.macro.service.MacroRequestException;
import com.govinc.macro.service.MacroRunService;
import com.govinc.macro.service.MacroService;
import com.govinc.macro.step.MacroIssue;
import com.govinc.macro.step.MacroStepHandlers;
import com.govinc.organization.OrgService;
import com.govinc.organization.OrgServiceRepository;
import com.govinc.organization.OrgUnit;
import com.govinc.organization.OrgUnitRepository;
import com.govinc.user.Role;
import com.govinc.user.User;
import com.govinc.user.UserRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * CR-007 C7-60 / C7-61 / C7-62: the creation services, the persistence of macros, the step handlers (rights per role,
 * validity when referenced entities are deleted, dependent field rules, name placeholders) at service level.
 */
@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:cr007_macro_rules;DB_CLOSE_DELAY=-1;DB_CLOSE_ON_EXIT=false;NON_KEYWORDS=USER,VALUE")
@ActiveProfiles("test")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class MacroStepRulesTest {

    @Autowired private ObjectMapper mapper;
    @Autowired private MacroService macroService;
    @Autowired private MacroRunService runService;
    @Autowired private LandingMacroService landingService;
    @Autowired private MacroStepHandlers handlers;
    @Autowired private AuthorizationService authorization;
    @Autowired private AssessmentCreationService creationService;
    @Autowired private AssessmentDirectUrlService directUrlService;
    @Autowired private MacroRepository macros;
    @Autowired private UserLandingMacroRepository landingRows;
    @Autowired private AssessmentRepository assessments;
    @Autowired private SecurityCatalogRepository catalogs;
    @Autowired private ComplianceCheckRepository complianceChecks;
    @Autowired private OrgUnitRepository orgUnits;
    @Autowired private OrgServiceRepository orgServices;
    @Autowired private UserRepository users;
    @Autowired private JdbcTemplate jdbc;

    private User ism;
    private Long catalogA;
    private Long catalogB;
    private Long checkB;
    private Long unitId;

    private User saveUser(String name, Role role) {
        User u = new User(name, "Tester", name + "@local");
        u.setRole(role);
        return users.save(u);
    }

    /** Signs in as the given user; the request-scoped authorization cache is renewed (a test runs inside one mock request). */
    private void as(String username, String role) {
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(new MockHttpServletRequest()));
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(username, "n/a",
                List.of(new SimpleGrantedAuthority("ROLE_" + role))));
    }

    @BeforeAll
    void setUp() {
        saveUser("mr-admin", Role.ADMIN);
        ism = saveUser("mr-ism", Role.INFORMATION_SECURITY_MANAGER);
        saveUser("mr-assessor", Role.ASSESSOR);
        saveUser("mr-delegate", Role.ASSESSMENT_DELEGATE);
        saveUser("mr-leader", Role.ORGANISATION_TEAM_LEADER);
        SecurityCatalog a = new SecurityCatalog();
        a.setName("MR Catalog A");
        catalogA = catalogs.save(a).getId();
        SecurityCatalog b = new SecurityCatalog();
        b.setName("MR Catalog B");
        b = catalogs.save(b);
        catalogB = b.getId();
        ComplianceCheck check = new ComplianceCheck();
        check.setName("MR Check B");
        check.setSecurityCatalog(b);
        checkB = complianceChecks.save(check).getId();
        unitId = newUnit("MR Unit");
    }

    @BeforeEach
    void ism() {
        as("mr-ism", "INFORMATION_SECURITY_MANAGER");
    }

    @AfterEach
    void clean() {
        SecurityContextHolder.clearContext();
        landingRows.deleteAll();
        macros.deleteAll();
    }

    private Long newUnit(String name) {
        OrgUnit unit = new OrgUnit();
        unit.setName(name);
        return orgUnits.save(unit).getId();
    }

    // ---------------------------------------------------------------- draft helpers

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

    private MacroDraft draft(String name, MacroDraft.StepDraft... steps) {
        return new MacroDraft(name, null, null, true, List.of(steps));
    }

    private MacroDraft.StepDraft assessmentStep(Object... namesAndFields) {
        return new MacroDraft.StepDraft("CREATE_ASSESSMENT", presets(namesAndFields));
    }

    private MacroDraft.StepDraft urlStep() {
        return new MacroDraft.StepDraft("CREATE_DIRECT_URL", presets("expiryDays", field("ASK", null)));
    }

    private List<String> issueKeys(List<MacroIssue> issues) {
        return issues.stream().map(MacroIssue::key).toList();
    }

    private List<MacroIssue> validate(Object... namesAndFields) {
        return macroService.validate(draft("Validate", assessmentStep(namesAndFields)), null);
    }

    // ---------------------------------------------------------------- rights per role (C7-62)

    @Test
    void theRightsToManageAndToPerformStepsFollowTheRole() {
        Map<String, Boolean> expected = Map.of("ADMIN", true, "INFORMATION_SECURITY_MANAGER", true, "ASSESSOR", false,
                "ASSESSMENT_DELEGATE", false, "ORGANISATION_TEAM_LEADER", false);
        Map<String, String> usernames = Map.of("ADMIN", "mr-admin", "INFORMATION_SECURITY_MANAGER", "mr-ism", "ASSESSOR", "mr-assessor",
                "ASSESSMENT_DELEGATE", "mr-delegate", "ORGANISATION_TEAM_LEADER", "mr-leader");
        long assessmentsBefore = assessments.count();
        macroService.create(draft("Rights", assessmentStep("name", field("FIXED", "x"), "catalog", field("FIXED", catalogA),
                "orgUnit", field("FIXED", unitId)), urlStep()), ism);
        for (Map.Entry<String, Boolean> entry : expected.entrySet()) {
            as(usernames.get(entry.getKey()), entry.getKey());
            boolean allowed = entry.getValue();
            assertThat(authorization.canManageMacros()).as(entry.getKey() + " manages macros").isEqualTo(allowed);
            assertThat(handlers.get(MacroStepType.CREATE_ASSESSMENT).isPermitted()).as(entry.getKey() + " creates assessments").isEqualTo(allowed);
            assertThat(handlers.get(MacroStepType.CREATE_DIRECT_URL).isPermitted()).as(entry.getKey() + " creates urls").isEqualTo(allowed);
            assertThat(macroService.visibleForCurrentUser()).as(entry.getKey() + " sees the macro").hasSize(allowed ? 1 : 0);
            assertThat(macroService.permitted(macros.findAll().get(0))).isEqualTo(allowed);
            if (!allowed) {
                Long id = macros.findAll().get(0).getId();
                assertThatThrownBy(() -> runService.run(id, Map.of())).isInstanceOf(MacroRequestException.class)
                        .extracting(e -> ((MacroRequestException) e).kind()).isEqualTo(MacroRequestException.Kind.FORBIDDEN);
                assertThatThrownBy(() -> runService.preview(id, Map.of())).isInstanceOf(MacroRequestException.class);
                assertThat(landingService.get(users.findByRoleOrderByIdAsc(Role.valueOf(entry.getKey())).get(0)).landing()).isEmpty();
            }
        }
        assertThat(assessments.count()).isEqualTo(assessmentsBefore);
    }

    @Test
    void aStepHandlerRechecksTheRightWhenItExecutes() {
        as("mr-assessor", "ASSESSOR");
        assertThatThrownBy(() -> handlers.get(MacroStepType.CREATE_ASSESSMENT).execute(null, null))
                .isInstanceOf(MacroRequestException.class);
        assertThatThrownBy(() -> handlers.get(MacroStepType.CREATE_DIRECT_URL).execute(null, null))
                .isInstanceOf(MacroRequestException.class);
    }

    // ---------------------------------------------------------------- validity of stored macros

    @Test
    void aMacroBecomesInvalidWhenAnyEntityItRefersToIsDeleted() {
        Long unitFor = newUnit("MR Doomed Unit");
        Long userFor = saveUser("mr-doomed-user", Role.ASSESSOR).getId();
        Long serviceFor = orgServices.save(new OrgService("MR Doomed Service", "d")).getId();
        SecurityCatalog c = new SecurityCatalog();
        c.setName("MR Doomed Catalog");
        c = catalogs.save(c);
        Long catalogFor = c.getId();
        ComplianceCheck check = new ComplianceCheck();
        check.setName("MR Doomed Check");
        check.setSecurityCatalog(c);
        Long checkFor = complianceChecks.save(check).getId();
        Long unitOfPredecessor = newUnit("MR Predecessor Unit");
        Assessment predecessor = new Assessment(catalogs.findById(catalogB).orElseThrow(), LocalDate.now(), "MR Doomed Predecessor", AssessmentStatus.CLOSED);
        predecessor.setOrgUnit(orgUnits.findById(unitOfPredecessor).orElseThrow());
        Long predecessorFor = assessments.save(predecessor).getId();

        Map<String, MacroDraft> byField = new java.util.LinkedHashMap<>();
        byField.put("orgUnit", draft("M orgUnit", assessmentStep("name", field("FIXED", "x"), "catalog", field("FIXED", catalogA), "orgUnit", field("FIXED", unitFor))));
        byField.put("users", draft("M users", assessmentStep("name", field("FIXED", "x"), "catalog", field("FIXED", catalogA), "orgUnit", field("ASK", null), "users", field("DEFAULT", List.of(userFor)))));
        byField.put("orgServices", draft("M services", assessmentStep("name", field("FIXED", "x"), "catalog", field("FIXED", catalogA), "orgUnit", field("ASK", null), "orgServices", field("FIXED", List.of(serviceFor)))));
        byField.put("catalog", draft("M catalog", assessmentStep("name", field("FIXED", "x"), "catalog", field("FIXED", catalogFor), "orgUnit", field("ASK", null))));
        byField.put("complianceCheck", draft("M check", assessmentStep("name", field("FIXED", "x"), "catalog", field("FIXED", catalogFor), "orgUnit", field("ASK", null), "complianceCheck", field("DEFAULT", checkFor))));
        byField.put("predecessor", draft("M predecessor", assessmentStep("name", field("FIXED", "x"), "catalog", field("FIXED", catalogB), "orgUnit", field("FIXED", unitOfPredecessor), "predecessor", field("FIXED", predecessorFor))));
        Map<String, Macro> created = new java.util.LinkedHashMap<>();
        byField.forEach((field, draft) -> created.put(field, macroService.create(draft, ism)));
        created.values().forEach(m -> assertThat(macroService.validity(m)).as(m.getName()).isEmpty());
        assertThat(macroService.visibleForCurrentUser()).hasSize(6);

        orgUnits.deleteById(unitFor);
        users.deleteById(userFor);
        orgServices.deleteById(serviceFor);
        complianceChecks.deleteById(checkFor);
        assessments.deleteById(predecessorFor);
        catalogs.deleteById(catalogFor);

        for (Map.Entry<String, Macro> entry : created.entrySet()) {
            List<MacroIssue> issues = macroService.validity(macros.findById(entry.getValue().getId()).orElseThrow());
            assertThat(issues).as(entry.getKey()).isNotEmpty();
            assertThat(issues).extracting(MacroIssue::key).contains("macro.validation.entityMissing");
            assertThat(issues).extracting(MacroIssue::field).contains(entry.getKey());
            assertThat(issues).extracting(MacroIssue::step).containsOnly(1);
        }
        assertThat(macroService.visibleForCurrentUser()).isEmpty();
    }

    // ---------------------------------------------------------------- dependent field rules (C7-62)

    @Test
    void dependentFieldsFollowTheRulesOfTheCreateForm() {
        assertThat(validate("name", field("FIXED", "x"), "catalog", field("FIXED", catalogA), "orgUnit", field("ASK", null))).isEmpty();
        // a compliance check needs a fixed catalog when it is fixed, and must belong to the catalog it is combined with
        assertThat(issueKeys(validate("name", field("FIXED", "x"), "catalog", field("DEFAULT", catalogA), "orgUnit", field("ASK", null),
                "complianceCheck", field("FIXED", checkB)))).contains("macro.validation.fixedNeedsFixed");
        assertThat(issueKeys(validate("name", field("FIXED", "x"), "catalog", field("FIXED", catalogA), "orgUnit", field("ASK", null),
                "complianceCheck", field("DEFAULT", checkB)))).containsExactly("macro.validation.complianceCheckCatalog");
        assertThat(validate("name", field("FIXED", "x"), "catalog", field("FIXED", catalogB), "orgUnit", field("ASK", null),
                "complianceCheck", field("FIXED", checkB))).isEmpty();
        assertThat(validate("name", field("FIXED", "x"), "catalog", field("ASK", null), "orgUnit", field("ASK", null),
                "complianceCheck", field("DEFAULT", checkB))).as("a default is only a suggestion").isEmpty();
        // a fixed predecessor needs a fixed catalog and organizational unit and must belong to both
        Assessment other = new Assessment(catalogs.findById(catalogB).orElseThrow(), LocalDate.now(), "MR Predecessor", AssessmentStatus.CLOSED);
        other.setOrgUnit(orgUnits.findById(unitId).orElseThrow());
        Long predecessorId = assessments.save(other).getId();
        assertThat(issueKeys(validate("name", field("FIXED", "x"), "catalog", field("FIXED", catalogB), "orgUnit", field("ASK", null),
                "predecessor", field("FIXED", predecessorId)))).contains("macro.validation.fixedNeedsFixed");
        assertThat(issueKeys(validate("name", field("FIXED", "x"), "catalog", field("FIXED", catalogA), "orgUnit", field("FIXED", unitId),
                "predecessor", field("FIXED", predecessorId)))).containsExactly("macro.validation.predecessorMismatch");
        assertThat(validate("name", field("FIXED", "x"), "catalog", field("FIXED", catalogB), "orgUnit", field("FIXED", unitId),
                "predecessor", field("FIXED", predecessorId))).isEmpty();
        // the direct link only works on the assessment of an earlier step
        assertThat(issueKeys(macroService.validate(draft("Url only", urlStep()), null))).containsExactly("macro.validation.needsEarlierStep");
        assertThat(issueKeys(macroService.validate(draft("Url last", assessmentStep("name", field("FIXED", "x"),
                "catalog", field("FIXED", catalogA), "orgUnit", field("ASK", null)), urlStep()), null))).isEmpty();
    }

    @Test
    void thePredecessorOfAnAnswerMustMatchCatalogAndUnit() {
        Assessment other = new Assessment(catalogs.findById(catalogB).orElseThrow(), LocalDate.now(), "MR Answer Predecessor", AssessmentStatus.CLOSED);
        other.setOrgUnit(orgUnits.findById(unitId).orElseThrow());
        Long predecessorId = assessments.save(other).getId();
        Macro macro = macroService.create(draft("Predecessor answer", assessmentStep("name", field("FIXED", "Successor"),
                "catalog", field("DEFAULT", catalogA), "orgUnit", field("ASK", null), "predecessor", field("ASK", null))), ism);
        JsonNode mismatch = answers(unitId, catalogA, predecessorId);
        MacroRunService.Plan plan = runService.preview(macro.getId(), Map.of(1, fields(mismatch)));
        assertThat(issueKeys(plan.issues())).containsExactly("macro.validation.predecessorMismatch");
        JsonNode match = answers(unitId, catalogB, predecessorId);
        assertThat(runService.preview(macro.getId(), Map.of(1, fields(match))).issues()).isEmpty();
    }

    private JsonNode answers(Long orgUnit, Long catalog, Long predecessor) {
        ObjectNode node = mapper.createObjectNode();
        node.put("orgUnit", orgUnit);
        node.put("catalog", catalog);
        node.put("predecessor", predecessor);
        return node;
    }

    private Map<String, JsonNode> fields(JsonNode node) {
        Map<String, JsonNode> fields = new java.util.LinkedHashMap<>();
        node.fields().forEachRemaining(e -> fields.put(e.getKey(), e.getValue()));
        return fields;
    }

    // ---------------------------------------------------------------- name placeholders (C7-62)

    @Test
    void thePlaceholdersOfTheNameAreResolvedWithTheAnswersAndTheRunningUser() {
        Macro macro = macroService.create(draft("Placeholders", assessmentStep("name", field("FIXED", "{date}|{year}|{month}|{orgUnit}|{catalog}|{user}"),
                "catalog", field("FIXED", catalogA), "orgUnit", field("ASK", null))), ism);
        MacroRunService.Plan plan = runService.preview(macro.getId(), Map.of(1, Map.of("orgUnit", mapper.valueToTree(unitId))));
        assertThat(plan.issues()).isEmpty();
        LocalDate today = LocalDate.now();
        assertThat(plan.steps().get(0).values().get("name")).isEqualTo(today + "|" + today.getYear() + "|"
                + String.format("%02d", today.getMonthValue()) + "|MR Unit|MR Catalog A|mr-ism Tester");

        Long longUnit = newUnit("U".repeat(200));
        Macro twice = macroService.create(draft("Truncated", assessmentStep("name", field("FIXED", "{orgUnit} {orgUnit}"),
                "catalog", field("FIXED", catalogA), "orgUnit", field("ASK", null))), ism);
        String name = (String) runService.preview(twice.getId(), Map.of(1, Map.of("orgUnit", mapper.valueToTree(longUnit))))
                .steps().get(0).values().get("name");
        assertThat(name).hasSize(255);
    }

    // ---------------------------------------------------------------- creation services (C7-60)

    @Test
    void theCreationServiceCreatesNothingForAnUnknownCatalogAndTheDirectUrlServiceSetsTheLifetime() {
        long before = assessments.count();
        assertThat(creationService.create(new AssessmentCreationService.Request(987654L, "x", null, null, null, null, null, false), ism)).isEmpty();
        assertThat(creationService.create(new AssessmentCreationService.Request(null, "x", null, null, null, null, null, false), ism)).isEmpty();
        assertThat(assessments.count()).isEqualTo(before);

        Optional<Assessment> created = creationService.create(new AssessmentCreationService.Request(catalogA, " ", unitId, null, null, null, null, true), ism);
        assertThat(created).isPresent();
        assertThat(created.get().getName()).isEqualTo("MR_Unit_" + LocalDate.now());
        assertThat(created.get().getCreatedBy().getId()).isEqualTo(ism.getId());

        AssessmentDirectUrlService.Created url = directUrlService.create(created.get().getId(), 3);
        assertThat(url.expirationDate()).isEqualTo(LocalDate.now().plusDays(3));
        AssessmentDirectUrlService.Created replaced = directUrlService.create(created.get().getId(), null);
        assertThat(replaced.token()).isNotEqualTo(url.token());
        assertThat(replaced.expirationDate()).isAfterOrEqualTo(LocalDate.now().plusDays(1));
        assertThatThrownBy(() -> directUrlService.create(987654L, null)).isInstanceOf(IllegalArgumentException.class);
    }

    // ---------------------------------------------------------------- persistence (C7-61)

    @Test
    void theTablesExistAndTheLandingSelectionIsRemovedWithItsUserOrMacro() {
        List<String> tables = jdbc.queryForList("SELECT TABLE_NAME FROM INFORMATION_SCHEMA.TABLES WHERE TABLE_SCHEMA = 'PUBLIC'", String.class);
        assertThat(tables).contains("MACROS", "MACRO_STEPS", "USER_LANDING_MACROS");
        Integer presetColumnLength = jdbc.queryForObject("SELECT CHARACTER_MAXIMUM_LENGTH FROM INFORMATION_SCHEMA.COLUMNS "
                + "WHERE TABLE_NAME = 'MACRO_STEPS' AND COLUMN_NAME = 'PRESETS_JSON'", Integer.class);
        assertThat(presetColumnLength).isGreaterThanOrEqualTo(20 * 1024);

        User creator = saveUser("mr-creator", Role.INFORMATION_SECURITY_MANAGER);
        Macro macro = macroService.create(draft("Owned", assessmentStep("name", field("FIXED", "x"), "catalog", field("FIXED", catalogA),
                "orgUnit", field("ASK", null))), creator);
        as("mr-creator", "INFORMATION_SECURITY_MANAGER");
        landingService.save(creator, List.of(macro.getId()));
        assertThat(landingRows.findByUserOrdered(creator.getId())).hasSize(1);

        macroService.onUserDeleted(creator.getId());
        assertThat(landingRows.findByUserOrdered(creator.getId())).isEmpty();
        Macro reloaded = macros.findById(macro.getId()).orElseThrow();
        assertThat(reloaded.getCreatedBy()).isNull();
        assertThat(reloaded.getModifiedBy()).isNull();
        users.deleteById(creator.getId());
        assertThat(users.findById(creator.getId())).isEmpty();
    }

    @Test
    void reorderingAndShorteningTheStepsKeepsTheStepPositionsUnique() {
        Macro macro = macroService.create(draft("Steps", assessmentStep("name", field("FIXED", "one"), "catalog", field("FIXED", catalogA),
                "orgUnit", field("ASK", null)), urlStep(), assessmentStep("name", field("FIXED", "two"), "catalog", field("FIXED", catalogA),
                "orgUnit", field("ASK", null))), ism);
        assertThat(macros.findById(macro.getId()).orElseThrow().getSteps()).extracting(s -> s.getPosition()).containsExactly(1, 2, 3);

        macroService.update(macro.getId(), draft("Steps", assessmentStep("name", field("FIXED", "two"), "catalog", field("FIXED", catalogA),
                "orgUnit", field("ASK", null)), assessmentStep("name", field("FIXED", "one"), "catalog", field("FIXED", catalogA),
                "orgUnit", field("ASK", null)), urlStep()), ism);
        assertThat(macros.findById(macro.getId()).orElseThrow().getSteps()).extracting(s -> s.getType())
                .containsExactly(MacroStepType.CREATE_ASSESSMENT, MacroStepType.CREATE_ASSESSMENT, MacroStepType.CREATE_DIRECT_URL);

        Macro shortened = macroService.update(macro.getId(), draft("Steps", assessmentStep("name", field("FIXED", "only"),
                "catalog", field("FIXED", catalogA), "orgUnit", field("ASK", null))), ism);
        assertThat(shortened.getSteps()).hasSize(1);
        assertThat(macros.findById(macro.getId()).orElseThrow().getSteps()).hasSize(1);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM MACRO_STEPS WHERE MACRO_ID = ?", Integer.class, macro.getId())).isEqualTo(1);
    }
}
