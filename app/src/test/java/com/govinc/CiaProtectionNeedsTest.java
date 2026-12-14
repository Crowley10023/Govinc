package com.govinc;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.govinc.assessment.Assessment;
import com.govinc.assessment.AssessmentRepository;
import com.govinc.assessment.AssessmentStatus;
import com.govinc.assessment.AssessmentUrlsService;
import com.govinc.assessment.CiaService;
import com.govinc.assessment.ProtectionLevel;
import com.govinc.catalog.SecurityCatalog;
import com.govinc.catalog.SecurityCatalogRepository;
import com.govinc.catalog.SecurityCatalogService;
import com.govinc.entity.GeneralConfig;
import com.govinc.service.GeneralConfigService;
import com.govinc.user.Role;
import com.govinc.user.User;
import com.govinc.user.UserRepository;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import java.awt.image.BufferedImage;
import java.time.LocalDate;
import java.util.Locale;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * CR-008 point 3: CIA protection needs per catalog: the switch, the rights (ADMIN/ISM and the creator edit, others get 403),
 * the derived criticality, hiding without deleting when the catalog switch is off, the read-only direct view data, the create
 * form, the texts per installation and the chart image for reports.
 */
@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:cr008_cia;DB_CLOSE_DELAY=-1;DB_CLOSE_ON_EXIT=false;NON_KEYWORDS=USER,VALUE")
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class CiaProtectionNeedsTest {

    @Autowired private MockMvc mockMvc;
    @Autowired private AssessmentRepository assessments;
    @Autowired private AssessmentUrlsService urlsService;
    @Autowired private UserRepository users;
    @Autowired private SecurityCatalogRepository catalogs;
    @Autowired private SecurityCatalogService catalogService;
    @Autowired private GeneralConfigService configService;
    @Autowired private CiaService ciaService;
    @Autowired private org.springframework.transaction.PlatformTransactionManager transactionManager;

    private Long ciaCatalogId;
    private Long plainCatalogId;
    private Long creatorId;

    private static RequestPostProcessor admin() { return user("ci-admin").roles("ADMIN"); }
    private static RequestPostProcessor ism() { return user("ci-ism").roles("INFORMATION_SECURITY_MANAGER"); }
    private static RequestPostProcessor creator() { return user("ci-creator").roles("ASSESSOR"); }
    private static RequestPostProcessor other() { return user("ci-other").roles("ASSESSOR"); }

    @BeforeAll
    void setUp() {
        newUser("ci-admin", Role.ADMIN);
        newUser("ci-ism", Role.INFORMATION_SECURITY_MANAGER);
        creatorId = newUser("ci-creator", Role.ASSESSOR);
        newUser("ci-other", Role.ASSESSOR);
        SecurityCatalog cia = new SecurityCatalog();
        cia.setName("CI Catalog with CIA");
        cia.setCiaEnabled(true);
        ciaCatalogId = catalogs.save(cia).getId();
        SecurityCatalog plain = new SecurityCatalog();
        plain.setName("CI Catalog without CIA");
        plainCatalogId = catalogs.save(plain).getId();
    }

    private Long newUser(String name, Role role) {
        User u = new User(name, name, name + "@local");
        u.setRole(role);
        return users.save(u).getId();
    }

    private Long newAssessment(Long catalogId, AssessmentStatus status) {
        Assessment a = new Assessment(catalogs.findById(catalogId).orElseThrow(), LocalDate.now(), "CI assessment", status);
        a.setCreatedBy(users.findById(creatorId).orElseThrow());
        return assessments.save(a).getId();
    }

    private ResultActions setCia(Long id, String body, RequestPostProcessor who) throws Exception {
        return mockMvc.perform(put("/assessment/{id}/cia", id).with(who).with(csrf()).contentType(MediaType.APPLICATION_JSON).content(body));
    }

    // ---------------------------------------------------------------- the switch

    @Test
    void theCatalogSwitchIsSavedByTheCatalogServiceAndDefaultsToOff() {
        assertThat(catalogs.findById(plainCatalogId).orElseThrow().isCiaEnabled()).isFalse();
        SecurityCatalog toggle = new SecurityCatalog();
        toggle.setName("CI toggle");
        toggle = catalogs.save(toggle);
        toggle.setCiaEnabled(true);
        catalogService.save(toggle);
        assertThat(catalogs.findById(toggle.getId()).orElseThrow().isCiaEnabled()).isTrue();
        toggle.setCiaEnabled(false);
        catalogService.save(toggle);
        assertThat(catalogs.findById(toggle.getId()).orElseThrow().isCiaEnabled()).isFalse();
    }

    // ---------------------------------------------------------------- editing and rights

    @Test
    void adminIsmAndTheCreatorEditAllThreeLevelsAndTheCriticalityIsTheHighest() throws Exception {
        Long id = newAssessment(ciaCatalogId, AssessmentStatus.OPEN);
        setCia(id, "{\"confidentiality\":\"HIGH\",\"integrity\":\"MEDIUM\",\"availability\":\"critical\"}", admin())
                .andExpect(status().isOk()).andExpect(jsonPath("$.values.availability").value("CRITICAL"))
                .andExpect(jsonPath("$.criticality").value("CRITICAL")).andExpect(jsonPath("$.canEdit").value(true));
        Assessment stored = assessments.findById(id).orElseThrow();
        assertThat(stored.getConfidentiality()).isEqualTo(ProtectionLevel.HIGH);
        assertThat(stored.getIntegrity()).isEqualTo(ProtectionLevel.MEDIUM);
        assertThat(stored.getAvailability()).isEqualTo(ProtectionLevel.CRITICAL);
        assertThat(stored.getCriticality()).isEqualTo(ProtectionLevel.CRITICAL);

        setCia(id, "{\"availability\":null}", ism()).andExpect(status().isOk())
                .andExpect(jsonPath("$.values.availability").doesNotExist())
                .andExpect(jsonPath("$.values.confidentiality").value("HIGH"))
                .andExpect(jsonPath("$.criticality").value("HIGH"));
        setCia(id, "{\"confidentiality\":\"\",\"integrity\":\"LOW\"}", creator()).andExpect(status().isOk())
                .andExpect(jsonPath("$.criticality").value("LOW"));
        setCia(id, "{\"integrity\":null}", admin()).andExpect(status().isOk()).andExpect(jsonPath("$.criticality").doesNotExist());
    }

    @Test
    void othersGet403InvalidLevelsAre400AndWrongStatesOrCatalogsAre409() throws Exception {
        Long id = newAssessment(ciaCatalogId, AssessmentStatus.OPEN);
        setCia(id, "{\"confidentiality\":\"HIGH\"}", other()).andExpect(status().isForbidden());
        assertThat(assessments.findById(id).orElseThrow().getConfidentiality()).isNull();
        setCia(id, "{\"confidentiality\":\"EXTREME\"}", admin()).andExpect(status().isBadRequest());
        setCia(id, "{\"confidentiality\":3}", admin()).andExpect(status().isBadRequest());
        setCia(987654L, "{\"confidentiality\":\"HIGH\"}", admin()).andExpect(status().isNotFound());
        mockMvc.perform(put("/assessment/{id}/cia", id).with(admin()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"confidentiality\":\"HIGH\"}")).andExpect(status().isForbidden());

        Long plain = newAssessment(plainCatalogId, AssessmentStatus.OPEN);
        setCia(plain, "{\"confidentiality\":\"HIGH\"}", admin()).andExpect(status().isConflict());
        Long closed = newAssessment(ciaCatalogId, AssessmentStatus.CLOSED);
        setCia(closed, "{\"confidentiality\":\"HIGH\"}", admin()).andExpect(status().isConflict());
    }

    @Test
    void theGetEndpointNeedsAccessToTheAssessmentAndReportsTheRightToEdit() throws Exception {
        Long id = newAssessment(ciaCatalogId, AssessmentStatus.OPEN);
        mockMvc.perform(get("/assessment/{id}/cia", id).with(ism())).andExpect(status().isOk())
                .andExpect(jsonPath("$.enabled").value(true)).andExpect(jsonPath("$.canEdit").value(true))
                .andExpect(jsonPath("$.levels[3].id").value("CRITICAL")).andExpect(jsonPath("$.levels[0].description").isNotEmpty());
        mockMvc.perform(get("/assessment/{id}/cia", id).with(other())).andExpect(status().isForbidden());
    }

    // ---------------------------------------------------------------- hidden, not deleted

    @Test
    void switchingTheCatalogOffHidesTheBlockAndTheDirectDataButKeepsTheValues() throws Exception {
        SecurityCatalog catalog = new SecurityCatalog();
        catalog.setName("CI switch");
        catalog.setCiaEnabled(true);
        catalog = catalogs.save(catalog);
        Long id = newAssessment(catalog.getId(), AssessmentStatus.OPEN);
        setCia(id, "{\"confidentiality\":\"HIGH\",\"integrity\":\"LOW\"}", admin()).andExpect(status().isOk());
        String url = urlsService.createOrReplaceUrl(id).getUrl();

        mockMvc.perform(get("/assessment/{id}", id).with(admin())).andExpect(status().isOk())
                .andExpect(content().string(containsString("id=\"cia-block\"")))
                .andExpect(content().string(containsString("id=\"cia-edit-btn\"")))
                .andExpect(content().string(containsString("id=\"cia-dialog\"")));
        JsonNode direct = json(mockMvc.perform(get("/assessment-direct/{url}/alldata", url)).andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(direct.get("cia").get("values").get("confidentiality").asText()).isEqualTo("HIGH");
        assertThat(direct.get("cia").get("criticality").asText()).isEqualTo("HIGH");
        assertThat(direct.get("cia").get("canEdit").asBoolean()).as("read-only in the direct view").isFalse();
        assertThat(direct.get("cia").get("levels").get(0).has("description")).as("labels only in the direct view").isFalse();

        catalog.setCiaEnabled(false);
        catalogService.save(catalog);
        mockMvc.perform(get("/assessment/{id}", id).with(admin())).andExpect(status().isOk())
                .andExpect(content().string(not(containsString("id=\"cia-block\""))));
        JsonNode hidden = json(mockMvc.perform(get("/assessment-direct/{url}/alldata", url)).andReturn().getResponse().getContentAsString());
        assertThat(hidden.has("cia")).isFalse();
        assertThat(assessments.findById(id).orElseThrow().getConfidentiality()).isEqualTo(ProtectionLevel.HIGH);

        catalog.setCiaEnabled(true);
        catalogService.save(catalog);
        mockMvc.perform(get("/assessment/{id}", id).with(admin())).andExpect(content().string(containsString("id=\"cia-block\"")));
    }

    @Test
    void theDirectViewHasNoWriteEndpointAndTheDetailsOfANonEditorShowNoEditControl() throws Exception {
        Long id = newAssessment(ciaCatalogId, AssessmentStatus.OPEN);
        String url = urlsService.createOrReplaceUrl(id).getUrl();
        int status = mockMvc.perform(put("/assessment-direct/{url}/cia", url).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"confidentiality\":\"HIGH\"}")).andReturn().getResponse().getStatus();
        assertThat(status / 100).as("no write endpoint: refused or redirected to the login").isNotEqualTo(2);
        assertThat(assessments.findById(id).orElseThrow().getConfidentiality()).isNull();

        new org.springframework.transaction.support.TransactionTemplate(transactionManager).executeWithoutResult(s -> {
            Assessment a = assessments.findById(id).orElseThrow();
            a.getUsers().add(users.findByEmail("ci-other@local").orElseThrow());
            assessments.save(a);
        });
        mockMvc.perform(get("/assessment/{id}", id).with(other())).andExpect(status().isOk())
                .andExpect(content().string(containsString("id=\"cia-block\"")))
                .andExpect(content().string(not(containsString("id=\"cia-edit-btn\""))));
    }

    // ---------------------------------------------------------------- create form

    @Test
    void theCreateFormStoresTheLevelsOnlyForCatalogsWithCiaAndIgnoresUnknownValues() throws Exception {
        long before = assessments.count();
        mockMvc.perform(post("/assessment/create").with(admin()).with(csrf()).param("catalogId", String.valueOf(ciaCatalogId)).param("name", "CI created")
                .param("confidentiality", "HIGH").param("integrity", "bogus").param("availability", "low")).andExpect(status().is3xxRedirection());
        Assessment created = assessments.findAll().stream().filter(a -> "CI created".equals(a.getName())).findFirst().orElseThrow();
        assertThat(created.getConfidentiality()).isEqualTo(ProtectionLevel.HIGH);
        assertThat(created.getIntegrity()).isNull();
        assertThat(created.getAvailability()).isEqualTo(ProtectionLevel.LOW);

        mockMvc.perform(post("/assessment/create").with(admin()).with(csrf()).param("catalogId", String.valueOf(plainCatalogId)).param("name", "CI plain")
                .param("confidentiality", "HIGH")).andExpect(status().is3xxRedirection());
        Assessment plain = assessments.findAll().stream().filter(a -> "CI plain".equals(a.getName())).findFirst().orElseThrow();
        assertThat(plain.getConfidentiality()).as("catalog without CIA").isNull();
        assertThat(assessments.count()).isEqualTo(before + 2);

        mockMvc.perform(get("/assessment/create").with(admin())).andExpect(status().isOk())
                .andExpect(content().string(containsString("id=\"ciaGroup\"")))
                .andExpect(content().string(containsString("data-cia=\"true\"")));
    }

    // ---------------------------------------------------------------- texts per installation and the chart

    @Test
    void levelDescriptionsAreTheTranslatedDefaultsUnlessTheInstallationSetsOwnTexts() throws Exception {
        String defaultText = ciaService.description(ProtectionLevel.HIGH);
        assertThat(defaultText).isNotBlank();
        mockMvc.perform(post("/config/general").with(admin()).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"ciaDescriptions\":{\"HIGH\":\"  Own text for high  \",\"LOW\":\"\"}}")).andExpect(status().isOk());
        assertThat(ciaService.description(ProtectionLevel.HIGH)).isEqualTo("Own text for high");
        assertThat(ciaService.description(ProtectionLevel.LOW)).isEqualTo(ciaService.defaultDescription(ProtectionLevel.LOW));
        mockMvc.perform(get("/config/general").with(admin())).andExpect(status().isOk())
                .andExpect(content().string(containsString("Own text for high")));
        mockMvc.perform(post("/config/general").with(admin()).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"ciaDescriptions\":{\"HIGH\":\"" + "x".repeat(501) + "\"}}")).andExpect(status().isBadRequest());
        assertThat(ciaService.description(ProtectionLevel.HIGH)).isEqualTo("Own text for high");

        mockMvc.perform(post("/config/general").with(admin()).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"ciaDescriptions\":{\"HIGH\":\"\"}}")).andExpect(status().isOk());
        GeneralConfig config = configService.getOrCreate();
        assertThat(config.getCiaDescriptionHigh()).isNull();
    }

    @Test
    void theRadarChartServiceRendersAnImageForReports() {
        BufferedImage image = ciaService.renderRadarChart(ProtectionLevel.HIGH, ProtectionLevel.MEDIUM, null, Locale.GERMAN, 400, 300);
        assertThat(image.getWidth()).isEqualTo(400);
        assertThat(image.getHeight()).isEqualTo(300);
        boolean hasColour = false;
        for (int x = 0; x < image.getWidth() && !hasColour; x += 3) {
            for (int y = 0; y < image.getHeight(); y += 3) {
                if ((image.getRGB(x, y) & 0xFFFFFF) != 0xFFFFFF) {
                    hasColour = true;
                    break;
                }
            }
        }
        assertThat(hasColour).as("the chart draws something").isTrue();
    }

    private static JsonNode json(String text) throws Exception {
        return new ObjectMapper().readTree(text);
    }
}
