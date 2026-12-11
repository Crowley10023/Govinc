package com.govinc.translation;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.govinc.assessment.Assessment;
import com.govinc.assessment.AssessmentControlAnswer;
import com.govinc.assessment.AssessmentDetails;
import com.govinc.assessment.AssessmentDetailsService;
import com.govinc.assessment.AssessmentRepository;
import com.govinc.assessment.AssessmentStatus;
import com.govinc.assessment.AssessmentUrlsService;
import com.govinc.catalog.SecurityCatalog;
import com.govinc.catalog.SecurityCatalogRepository;
import com.govinc.catalog.SecurityControl;
import com.govinc.catalog.SecurityControlDomain;
import com.govinc.catalog.SecurityControlDomainRepository;
import com.govinc.catalog.SecurityControlRepository;
import com.govinc.maturity.MaturityAnswer;
import com.govinc.maturity.MaturityAnswerRepository;
import com.govinc.maturity.MaturityModel;
import com.govinc.maturity.MaturityModelRepository;
import com.govinc.user.Role;
import com.govinc.user.User;
import com.govinc.user.UserRepository;
import com.govinc.util.OpenAIUtil;
import org.apache.poi.ss.usermodel.DataFormatter;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.function.BooleanSupplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * CR-008 point 5 through HTTP: rights (403) and CSRF of the translations page and API, coverage numbers, the direct-view
 * payload (translated texts, marker, originals), the assessment details, the on-demand translation of a comment (only on the
 * click, original untouched, not in the direct view), the Excel export in a content language and its re-import, the general
 * configuration and the catalog list. The AI layer is the recording fake {@link RecordingAi}; no network.
 */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:cr008_translation_web;DB_CLOSE_DELAY=-1;DB_CLOSE_ON_EXIT=false;NON_KEYWORDS=USER,VALUE",
        "app.translation.queue.autostart=false", "app.translation.batch-max-items=6"})
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class ContentTranslationWebTest {

    private static final RequestPostProcessor ADMIN = user("admin").roles("ADMIN");
    private static final RequestPostProcessor ASSESSOR = user("tr-assessor").roles("ASSESSOR");
    private static final RequestPostProcessor OUTSIDER = user("outsider").roles("ASSESSMENT_DELEGATE");
    private static final String COMMENT = "The supplier reviews passwords every year.";

    @Autowired private MockMvc mockMvc;
    @Autowired private ContentTranslationRepository rows;
    @Autowired private ContentLanguages contentLanguages;
    @Autowired private TranslationQueue queue;
    @Autowired private UserRepository userRepository;
    @Autowired private SecurityCatalogRepository catalogRepository;
    @Autowired private SecurityControlRepository controlRepository;
    @Autowired private SecurityControlDomainRepository domainRepository;
    @Autowired private MaturityAnswerRepository answerRepository;
    @Autowired private MaturityModelRepository modelRepository;
    @Autowired private AssessmentRepository assessmentRepository;
    @Autowired private AssessmentDetailsService detailsService;
    @Autowired private AssessmentUrlsService urlsService;
    @MockBean private OpenAIUtil openAIUtil;

    private final RecordingAi ai = new RecordingAi();
    private final ObjectMapper mapper = new ObjectMapper();
    private Long catalogId;
    private Long control1;
    private Long control2;
    private Long domainId;
    private Long answerId;
    private Long assessmentId;
    private String directUrl;

    @BeforeAll
    void setUp() {
        if (userRepository.findByEmail("admin@example.com").isEmpty()) {
            User admin = new User("admin", "", "admin@example.com");
            admin.setRole(Role.ADMIN);
            userRepository.save(admin);
        }
        User assessor = new User("tr-assessor", "tr-assessor", "tr-assessor@local");
        assessor.setRole(Role.ASSESSOR);
        userRepository.save(assessor);
        User outsider = new User("Olaf", "Outsider", "outsider@local");
        outsider.setRole(Role.ASSESSMENT_DELEGATE);
        userRepository.save(outsider);

        MaturityAnswer answer = new MaturityAnswer("Mostly implemented", "Most of it is in place");
        answer.setRating(75);
        answer = answerRepository.save(answer);
        answerId = answer.getId();
        MaturityModel model = new MaturityModel();
        model.setName("Web model");
        model.setMaturityAnswers(new LinkedHashSet<>(List.of(answer)));
        model = modelRepository.save(model);
        SecurityControlDomain domain = domainRepository.save(new SecurityControlDomain("Access control", "Who may do what"));
        domainId = domain.getId();
        SecurityControl c1 = new SecurityControl("Password policy", "Passwords are long and unique.", "WB-1");
        c1.setSecurityControlDomain(domain);
        c1 = controlRepository.save(c1);
        SecurityControl c2 = new SecurityControl("Backup", "Backups are made and tested every month.", "WB-2");
        c2.setSecurityControlDomain(domain);
        c2 = controlRepository.save(c2);
        control1 = c1.getId();
        control2 = c2.getId();
        SecurityCatalog catalog = new SecurityCatalog();
        catalog.setName("Web catalog");
        catalog.setDescription("A catalog for the web tests");
        catalog.setHeadline("Please answer every control");
        catalog.setRevision("1.0");
        catalog.setSourceLanguage("en");
        catalog.setMaturityModel(model);
        catalog.setSecurityControls(new LinkedHashSet<>(List.of(c1, c2)));
        catalogId = catalogRepository.save(catalog).getId();

        Assessment assessment = assessmentRepository.save(
                new Assessment(catalogRepository.findById(catalogId).orElseThrow(), LocalDate.now(), "Web assessment", AssessmentStatus.OPEN));
        assessmentId = assessment.getId();
        AssessmentDetails details = new AssessmentDetails();
        details.getAssessments().add(assessmentRepository.findById(assessmentId).orElseThrow());
        MaturityAnswer given = answerRepository.findById(answerId).orElseThrow();
        details.getControlAnswers().add(new AssessmentControlAnswer(controlRepository.findById(control1).orElseThrow(), given, COMMENT));
        details.getControlAnswers().add(new AssessmentControlAnswer(controlRepository.findById(control2).orElseThrow(), given));
        detailsService.save(details);
        directUrl = urlsService.createOrReplaceUrl(assessmentId).getUrl();
    }

    @BeforeEach
    void reset() {
        ai.reset();
        ai.install(openAIUtil);
        rows.deleteAll();
        catalogRepository.updateTranslationLanguages(catalogId, null);
        catalogRepository.updateTranslationGlossary(catalogId, null);
        catalogRepository.updateSourceLanguage(catalogId, "en");
        contentLanguages.set(List.of());
        SecurityControl backup = controlRepository.findById(control2).orElseThrow();
        backup.setName("Backup");
        controlRepository.save(backup);
        SecurityCatalog catalog = catalogRepository.findById(catalogId).orElseThrow();
        catalog.setDescription("A catalog for the web tests");
        catalogRepository.save(catalog);
        ai.reset();
        ai.install(openAIUtil);
    }

    // ---- helpers ---------------------------------------------------------------------------------------------------

    private String base() {
        return "/security-catalog/" + catalogId + "/translations";
    }

    private JsonNode json(String body) throws Exception {
        return mapper.readTree(body);
    }

    private JsonNode adminJson(org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder request, int status) throws Exception {
        return json(mockMvc.perform(request.with(ADMIN).with(csrf())).andExpect(status().is(status)).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8));
    }

    private JsonNode postJson(String path, String body, int status) throws Exception {
        return adminJson(post(base() + path).contentType(MediaType.APPLICATION_JSON).content(body), status);
    }

    private JsonNode putJson(String path, String body, int status) throws Exception {
        return adminJson(put(base() + path).contentType(MediaType.APPLICATION_JSON).content(body), status);
    }

    private JsonNode overview() throws Exception {
        return adminJson(get(base() + "/overview"), 200);
    }

    private JsonNode coverage(JsonNode overview, String language) {
        for (JsonNode row : overview.get("coverage")) if (language.equals(row.get("language").asText())) return row;
        throw new AssertionError("no coverage row for " + language);
    }

    private void addLanguage(String language) throws Exception {
        JsonNode job = postJson("/jobs", "{\"language\":\"" + language + "\",\"mode\":\"ADD\"}", 202);
        String id = job.get("id").asText();
        await(() -> {
            try {
                return adminJson(get(base() + "/jobs/" + id), 200).get("finished").asBoolean();
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        }, 15_000);
        assertThat(adminJson(get(base() + "/jobs/" + id), 200).get("state").asText()).isEqualTo("DONE");
    }

    private static void await(BooleanSupplier condition, long millis) throws InterruptedException {
        long end = System.currentTimeMillis() + millis;
        while (!condition.getAsBoolean() && System.currentTimeMillis() < end) Thread.sleep(40);
        assertThat(condition.getAsBoolean()).as("condition reached within " + millis + " ms").isTrue();
    }

    private String text(org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder request) throws Exception {
        return mockMvc.perform(request).andExpect(status().isOk()).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
    }

    // ---- rights and CSRF -------------------------------------------------------------------------------------------

    @Test
    void theTranslationsPageAndItsApiNeedTheSecurityFrameworkRight() throws Exception {
        for (RequestPostProcessor denied : List.of(ASSESSOR, OUTSIDER)) {
            // pages are answered with a redirect to the not-authorized view, API calls with 403
            mockMvc.perform(get(base()).with(denied)).andExpect(status().is3xxRedirection()).andExpect(redirectedUrl("/not-authorized"));
            mockMvc.perform(get(base() + "/overview").accept(MediaType.APPLICATION_JSON).with(denied)).andExpect(status().isForbidden());
            mockMvc.perform(get(base() + "/items").param("language", "de").accept(MediaType.APPLICATION_JSON).with(denied)).andExpect(status().isForbidden());
            mockMvc.perform(post(base() + "/estimate").with(denied).with(csrf()).contentType(MediaType.APPLICATION_JSON).content("{\"language\":\"de\"}"))
                    .andExpect(status().isForbidden());
            mockMvc.perform(post(base() + "/jobs").with(denied).with(csrf()).contentType(MediaType.APPLICATION_JSON).content("{\"language\":\"de\"}"))
                    .andExpect(status().isForbidden());
            mockMvc.perform(put(base() + "/text").with(denied).with(csrf()).contentType(MediaType.APPLICATION_JSON).content("{}")).andExpect(status().isForbidden());
            mockMvc.perform(delete(base() + "/languages/de").accept(MediaType.APPLICATION_JSON).with(denied).with(csrf())).andExpect(status().isForbidden());
            mockMvc.perform(put(base() + "/glossary").with(denied).with(csrf()).contentType(MediaType.APPLICATION_JSON).content("{}")).andExpect(status().isForbidden());
        }
        String page = text(get(base()).with(ADMIN));
        assertThat(page).contains("trAddLanguage").contains("trSourceSelect").contains("catalog-translations.js");
        mockMvc.perform(get("/security-catalog/{id}/translations", 987654L).with(ADMIN)).andExpect(status().is3xxRedirection());
        assertThat(ai.calls.get()).isZero();
    }

    @Test
    void everyMutationRequiresTheCsrfToken() throws Exception {
        for (var request : List.of(
                post(base() + "/estimate").contentType(MediaType.APPLICATION_JSON).content("{\"language\":\"de\"}"),
                post(base() + "/jobs").contentType(MediaType.APPLICATION_JSON).content("{\"language\":\"de\"}"),
                put(base() + "/source-language").contentType(MediaType.APPLICATION_JSON).content("{\"language\":\"de\"}"),
                put(base() + "/text").contentType(MediaType.APPLICATION_JSON).content("{}"),
                delete(base() + "/languages/de"),
                post("/assessment/" + assessmentId + "/control/" + control1 + "/comment-translation"))) {
            int code = mockMvc.perform(request.with(ADMIN)).andReturn().getResponse().getStatus();
            assertThat(code).as(request.buildRequest(new org.springframework.mock.web.MockServletContext()).getRequestURI()).isIn(302, 403);
        }
        assertThat(catalogRepository.findById(catalogId).orElseThrow().getSourceLanguage()).isEqualTo("en");
        assertThat(ai.calls.get()).isZero();
    }

    // ---- add language, coverage ---------------------------------------------------------------------------------------

    @Test
    void addLanguageShowsAnEstimateRunsAsAJobAndTheCoverageReflectsIt() throws Exception {
        JsonNode estimate = postJson("/estimate", "{\"language\":\"de\"}", 200);
        assertThat(estimate.get("texts").asInt()).as("catalog 3 + controls 4 + domain 2 + answer 2").isEqualTo(11);
        assertThat(estimate.get("characters").asLong()).isGreaterThan(100);
        assertThat(ai.calls.get()).as("the estimate sends nothing").isZero();
        assertThat(overview().get("coverage")).as("nothing is added by an estimate").isEmpty();

        JsonNode job = postJson("/jobs", "{\"language\":\"de\",\"mode\":\"ADD\"}", 202);
        assertThat(job.get("language").asText()).isEqualTo("de");
        String id = job.get("id").asText();
        await(() -> {
            try {
                return adminJson(get(base() + "/jobs/" + id), 200).get("finished").asBoolean();
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        }, 15_000);
        JsonNode finished = adminJson(get(base() + "/jobs/" + id), 200);
        assertThat(finished.get("state").asText()).isEqualTo("DONE");
        assertThat(finished.get("percent").asInt()).isEqualTo(100);
        assertThat(finished.get("translated").asInt()).isEqualTo(11);
        assertThat(finished.get("characters").asLong()).isEqualTo(estimate.get("characters").asLong());
        assertThat(coverage(overview(), "de").get("translated").asInt()).isEqualTo(11);
        // another job of the same catalog is unknown to this catalog's URL space
        mockMvc.perform(get("/security-catalog/{id}/translations/jobs/{job}", 987654L, id).with(ADMIN)).andExpect(status().isNotFound());
        // cancelling a finished job is harmless; an unknown job is a 404
        adminJson(post(base() + "/jobs/" + id + "/cancel"), 200);
        adminJson(post(base() + "/jobs/unknown/cancel"), 404);
    }

    @Test
    void coverageCountsTranslatedStaleFailedReviewedAndManualTexts() throws Exception {
        assertThat(overview().get("coverage")).as("no language added yet").isEmpty();
        addLanguage("de");
        JsonNode de = coverage(overview(), "de");
        assertThat(de.get("total").asInt()).isEqualTo(11);
        assertThat(de.get("translated").asInt()).isEqualTo(11);
        assertThat(de.get("percent").asInt()).isEqualTo(100);
        assertThat(de.get("missing").asInt() + de.get("stale").asInt() + de.get("failed").asInt()).isZero();

        // one text edited by hand, one confirmed, one whose original changed afterwards
        putJson("/text", "{\"type\":\"CONTROL\",\"id\":" + control2 + ",\"field\":\"name\",\"language\":\"de\",\"text\":\"Datensicherung\"}", 200);
        postJson("/text/review", "{\"type\":\"CONTROL\",\"id\":" + control1 + ",\"field\":\"detail\",\"language\":\"de\"}", 200);
        SecurityCatalog catalog = catalogRepository.findById(catalogId).orElseThrow();
        catalog.setDescription("A changed description of the catalog");
        catalogRepository.save(catalog);
        await(() -> rows.findByEntityTypeAndEntityIdAndFieldNameAndLanguage("CATALOG", catalogId, "description", "de")
                .map(r -> r.getStatus() == TranslationStatus.STALE).orElse(false), 5_000);

        JsonNode state = overview();
        de = coverage(state, "de");
        assertThat(de.get("manual").asInt()).isEqualTo(1);
        assertThat(de.get("reviewed").asInt()).isEqualTo(1);
        assertThat(de.get("stale").asInt()).isEqualTo(1);
        assertThat(de.get("translated").asInt()).as("the stale text is not counted as translated").isEqualTo(10);
        assertThat(de.get("percent").asInt()).isEqualTo(91);

        JsonNode stale = adminJson(get(base() + "/items").param("language", "de").param("status", "STALE"), 200);
        assertThat(stale.get("total").asInt()).isEqualTo(1);
        assertThat(stale.get("items").get(0).get("source").asText()).isEqualTo("A changed description of the catalog");
        assertThat(stale.get("items").get(0).get("outdated").asBoolean()).isTrue();
        JsonNode manual = adminJson(get(base() + "/items").param("language", "de").param("status", "MANUAL"), 200);
        assertThat(manual.get("items").get(0).get("translation").asText()).isEqualTo("Datensicherung");
        assertThat(adminJson(get(base() + "/items").param("language", "de").param("q", "backup"), 200).get("total").asInt()).isGreaterThanOrEqualTo(2);
    }

    @Test
    void aTextOfAnotherCatalogCannotBeAddressedAndManualTextsCannotBeRegenerated() throws Exception {
        addLanguage("de");
        postJson("/text/regenerate", "{\"type\":\"CONTROL\",\"id\":987654,\"field\":\"name\",\"language\":\"de\"}", 404);
        putJson("/text", "{\"type\":\"CONTROL\",\"id\":" + control2 + ",\"field\":\"nonsense\",\"language\":\"de\",\"text\":\"x\"}", 404);
        putJson("/text", "{\"type\":\"CONTROL\",\"id\":" + control2 + ",\"field\":\"name\",\"language\":\"de\",\"text\":\"  \"}", 400);
        putJson("/text", "{\"type\":\"CONTROL\",\"id\":" + control2 + ",\"field\":\"name\",\"language\":\"en\",\"text\":\"x\"}", 400);
        putJson("/text", "{\"type\":\"CONTROL\",\"id\":" + control2 + ",\"field\":\"name\",\"language\":\"de\",\"text\":\"" + "x".repeat(300) + "\"}", 400);
        putJson("/text", "{\"type\":\"CONTROL\",\"id\":" + control2 + ",\"field\":\"name\",\"language\":\"de\",\"text\":\"Datensicherung\"}", 200);
        ai.prompts.clear();
        JsonNode refused = postJson("/text/regenerate", "{\"type\":\"CONTROL\",\"id\":" + control2 + ",\"field\":\"name\",\"language\":\"de\"}", 409);
        assertThat(refused.get("error").asText()).isEqualTo("MANUAL");
        assertThat(ai.prompts).isEmpty();
        // another text can be regenerated and confirmed
        JsonNode done = postJson("/text/regenerate", "{\"type\":\"CONTROL\",\"id\":" + control1 + ",\"field\":\"name\",\"language\":\"de\"}", 200);
        assertThat(done.get("translation").asText()).isEqualTo("(German) Password policy");
        postJson("/text/review", "{\"type\":\"CONTROL\",\"id\":" + control1 + ",\"field\":\"name\",\"language\":\"de\"}", 200);
        postJson("/text/review", "{\"type\":\"CONTROL\",\"id\":" + control1 + ",\"field\":\"name\",\"language\":\"de\"}", 409);
    }

    @Test
    void theSourceLanguageCanBeDetectedConfirmedAndClearedAndTheGlossarySaved() throws Exception {
        ai.detectedLanguage = "de";
        JsonNode detection = postJson("/detect-source", "", 200);
        assertThat(detection.get("language").asText()).isEqualTo("de");
        assertThat(catalogRepository.findById(catalogId).orElseThrow().getSourceLanguage()).as("a detection is only a suggestion").isEqualTo("en");
        assertThat(ai.prompts.get(0)).contains("Password policy").doesNotContain("@");

        putJson("/source-language", "{\"language\":\"de\"}", 200);
        assertThat(catalogRepository.findById(catalogId).orElseThrow().getSourceLanguage()).isEqualTo("de");
        putJson("/source-language", "{\"language\":\"it\"}", 400);
        putJson("/source-language", "{\"language\":\"\"}", 200);
        assertThat(catalogRepository.findById(catalogId).orElseThrow().getSourceLanguage()).isNull();
        assertThat(postJson("/jobs", "{\"language\":\"fr\"}", 409).get("error").asText()).isEqualTo("SOURCE_LANGUAGE_MISSING");

        putJson("/glossary", "{\"glossary\":\"de: Backup = Datensicherung\"}", 200);
        assertThat(catalogRepository.findById(catalogId).orElseThrow().getTranslationGlossary()).isEqualTo("de: Backup = Datensicherung");
        putJson("/glossary", "{\"glossary\":\"" + "x".repeat(TranslationGlossary.MAX_LENGTH + 1) + "\"}", 400);
    }

    @Test
    void deletingALanguageRemovesItsTexts() throws Exception {
        addLanguage("de");
        assertThat(rows.count()).isEqualTo(11);
        JsonNode result = adminJson(delete(base() + "/languages/de"), 200);
        assertThat(result.get("removed").asInt()).isEqualTo(11);
        assertThat(rows.count()).isZero();
        assertThat(overview().get("coverage")).isEmpty();
    }

    // ---- consumers ---------------------------------------------------------------------------------------------------

    @Test
    void theDirectViewPayloadHasTheTranslatedTextsTheMarkerAndTheOriginals() throws Exception {
        addLanguage("de");

        JsonNode de = json(text(get("/assessment-direct/{url}/alldata", directUrl).param("lang", "de")));
        assertThat(de.get("contentLanguage").asText()).isEqualTo("de");
        assertThat(de.get("sourceLanguage").asText()).isEqualTo("en");
        // the originals are still where they were: answers are exchanged by their stored text
        assertThat(de.get("controls").get(0).get("name").asText()).isIn("Backup", "Password policy");
        assertThat(de.get("maturityAnswers").get(0).get("answer").asText()).isEqualTo("Mostly implemented");
        assertThat(de.get("controlAnswers").get(control2.toString()).asText()).isEqualTo("Mostly implemented");
        JsonNode translation = de.get("translation");
        assertThat(translation.get("language").asText()).isEqualTo("de");
        assertThat(translation.get("count").asInt()).isEqualTo(5);
        JsonNode control = translation.get("controls").get(control2.toString());
        assertThat(control.get("name").asText()).isEqualTo("(German) Backup");
        assertThat(control.get("detail").asText()).isEqualTo("(German) Backups are made and tested every month.");
        assertThat(control.get("status").asText()).isEqualTo("MACHINE");
        assertThat(control.get("machine").asBoolean()).as("marker: machine translated").isTrue();
        assertThat(control.get("stale").asBoolean()).isFalse();
        assertThat(translation.get("domains").get(domainId.toString()).get("name").asText()).isEqualTo("(German) Access control");
        assertThat(translation.get("maturityAnswers").get(answerId.toString()).get("answer").asText()).isEqualTo("(German) Mostly implemented");
        assertThat(translation.get("catalogHeadline").get("text").asText()).isEqualTo("(German) Please answer every control");

        // the source language, a language that is not looked up and a missing translation never produce a translation
        assertThat(json(text(get("/assessment-direct/{url}/alldata", directUrl).param("lang", "en"))).has("translation")).isFalse();
        JsonNode french = json(text(get("/assessment-direct/{url}/alldata", directUrl).param("lang", "fr")));
        assertThat(french.has("translation")).isFalse();
        assertThat(french.get("contentLanguage").asText()).isEqualTo("fr");
        // a manager edits a text: the changed original is flagged for the interviewee until it is translated again
        SecurityControl changed = controlRepository.findById(control2).orElseThrow();
        changed.setName("Backups");
        controlRepository.save(changed);
        JsonNode afterChange = json(text(get("/assessment-direct/{url}/alldata", directUrl).param("lang", "de")));
        JsonNode stale = afterChange.get("translation").get("controls").get(control2.toString());
        assertThat(stale.get("name").asText()).as("the old translation is shown until the new one exists").isEqualTo("(German) Backup");
        assertThat(stale.get("stale").asBoolean()).isTrue();
        assertThat(afterChange.get("controls").toString()).contains("Backups");
        // no payload ever carries a translation of a comment
        assertThat(de.toString()).doesNotContain("(German) " + COMMENT);
        String page = text(get("/assessment-direct/{url}", directUrl));
        assertThat(page).contains("directTranslation").contains("content-translation.js");
    }

    @Test
    void theAssessmentDetailsShowTranslatedTextsWithTheLanguageAndAToggle() throws Exception {
        addLanguage("de");
        String html = text(get("/assessment/{id}", assessmentId).param("lang", "de").with(ADMIN));
        assertThat(html).contains("(German) Backup").contains("data-gx-original=\"Backup\"").contains("lang=\"de\"");
        assertThat(html).contains("(German) Access control").contains("(German) Mostly implemented");
        assertThat(html).contains("data-gx-tr-banner").contains("data-gx-tr-toggle");
        String english = text(get("/assessment/{id}", assessmentId).param("lang", "en").with(ADMIN));
        assertThat(english).doesNotContain("data-gx-tr-banner").doesNotContain("(German)");
        String french = text(get("/assessment/{id}", assessmentId).param("lang", "fr").with(ADMIN));
        assertThat(french).as("fr is not looked up: original texts").contains(">Backup<").doesNotContain("data-gx-tr-banner");
    }

    @Test
    void theCatalogListShowsTheTranslatedCatalogName() throws Exception {
        addLanguage("de");
        String list = text(get("/security-catalog/list").param("lang", "de").with(ADMIN));
        assertThat(list).contains("(German) Web catalog").contains("(German) A catalog for the web tests");
        assertThat(text(get("/security-catalog/list").param("lang", "en").with(ADMIN))).doesNotContain("(German)");
    }

    @Test
    void theExcelExportUsesTheContentLanguageAndAnExportInThatLanguageCanBeReImported() throws Exception {
        addLanguage("de");
        byte[] translated = mockMvc.perform(get("/assessment/{id}/excel", assessmentId).param("contentLang", "de").with(ADMIN))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray();
        try (XSSFWorkbook wb = new XSSFWorkbook(new ByteArrayInputStream(translated))) {
            Sheet sheet = wb.getSheetAt(0);
            DataFormatter fmt = new DataFormatter();
            boolean found = false;
            for (Row row : sheet) {
                if ("(German) Backup".equals(fmt.formatCellValue(row.getCell(2)))) {
                    found = true;
                    assertThat(fmt.formatCellValue(row.getCell(0))).isEqualTo("(German) Access control");
                    assertThat(fmt.formatCellValue(row.getCell(3))).isEqualTo("(German) Backups are made and tested every month.");
                    assertThat(fmt.formatCellValue(row.getCell(4))).isEqualTo("(German) Mostly implemented");
                    assertThat(fmt.formatCellValue(row.getCell(1))).isEqualTo("WB-2");
                }
            }
            assertThat(found).isTrue();
            assertThat(fmt.formatCellValue(sheet.getRow(2).getCell(1))).isEqualTo("(German) Web catalog");
        }
        // the language of the requesting user is the default, the original wording is used when it is the source language
        byte[] byUser = mockMvc.perform(get("/assessment/{id}/excel", assessmentId).param("lang", "de").with(ADMIN)).andReturn().getResponse().getContentAsByteArray();
        byte[] original = mockMvc.perform(get("/assessment/{id}/excel", assessmentId).param("lang", "en").with(ADMIN)).andReturn().getResponse().getContentAsByteArray();
        assertThat(new String(byUser, StandardCharsets.ISO_8859_1)).isNotEqualTo(new String(original, StandardCharsets.ISO_8859_1));
        try (XSSFWorkbook wb = new XSSFWorkbook(new ByteArrayInputStream(original))) {
            DataFormatter fmt = new DataFormatter();
            boolean found = false;
            for (Row row : wb.getSheetAt(0)) if ("Backup".equals(fmt.formatCellValue(row.getCell(2)))) found = true;
            assertThat(found).isTrue();
        }

        // the translated workbook is written back like an original one: control and answer are found by their translated texts
        JsonNode translatedImport = json(mockMvc.perform(multipart("/assessment/{id}/import/upload", assessmentId)
                        .file(new MockMultipartFile("file", "t.xlsx", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", translated))
                        .with(csrf()).with(ADMIN))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8));
        assertThat(translatedImport.get("directApply").asBoolean()).isTrue();
        assertThat(translatedImport.get("matched").asInt()).isEqualTo(2);
        JsonNode originalImport = json(mockMvc.perform(multipart("/assessment/{id}/import/upload", assessmentId)
                        .file(new MockMultipartFile("file", "o.xlsx", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", original))
                        .with(csrf()).with(ADMIN))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8));
        assertThat(originalImport.get("matched").asInt()).isEqualTo(2);
    }

    // ---- comments --------------------------------------------------------------------------------------------------

    @Test
    void aCommentIsTranslatedOnlyOnTheClickAndTheOriginalStaysUntouched() throws Exception {
        addLanguage("de");
        ai.reset();
        ai.install(openAIUtil);

        // opening pages, the direct view and an export never send a comment to the AI
        text(get("/assessment/{id}", assessmentId).param("lang", "de").with(ADMIN));
        text(get("/assessment-direct/{url}/alldata", directUrl).param("lang", "de"));
        mockMvc.perform(get("/assessment/{id}/excel", assessmentId).param("lang", "de").with(ADMIN)).andExpect(status().isOk());
        assertThat(ai.promptsContaining(COMMENT)).isEmpty();
        assertThat(text(get("/assessment/{id}", assessmentId).param("lang", "en").with(ADMIN))).contains("data-gx-translate-comment")
                .contains("The comment is sent to the AI provider only when you press Translate");

        String url = "/assessment/" + assessmentId + "/control/" + control1 + "/comment-translation";
        JsonNode first = json(mockMvc.perform(post(url).param("lang", "de").with(ADMIN).with(csrf())).andExpect(status().isOk()).andReturn()
                .getResponse().getContentAsString(StandardCharsets.UTF_8));
        assertThat(first.get("translation").asText()).isEqualTo("(German) " + COMMENT);
        assertThat(first.get("language").asText()).isEqualTo("de");
        assertThat(first.get("cached").asBoolean()).isFalse();
        assertThat(ai.promptsContaining(COMMENT)).hasSize(1);

        // cached as a ContentTranslation of the answer comment: clicking again sends nothing
        JsonNode second = json(mockMvc.perform(post(url).param("lang", "de").with(ADMIN).with(csrf())).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8));
        assertThat(second.get("cached").asBoolean()).isTrue();
        assertThat(second.get("translation").asText()).isEqualTo("(German) " + COMMENT);
        assertThat(ai.promptsContaining(COMMENT)).hasSize(1);
        ContentTranslation stored = rows.findAll().stream().filter(r -> TranslationTypes.ANSWER_COMMENT.equals(r.getEntityType())).findFirst().orElseThrow();
        assertThat(stored.getSourceHash()).isEqualTo(TranslationTypes.hash(COMMENT));
        assertThat(stored.getLanguage()).isEqualTo("de");

        // the original is unchanged and the direct view neither contains nor shows the translation
        AssessmentDetails details = detailsService.findByAssessmentId(assessmentId).orElseThrow();
        assertThat(details.getControlAnswers()).extracting(AssessmentControlAnswer::getComment).contains(COMMENT).doesNotContain("(German) " + COMMENT);
        assertThat(text(get("/assessment-direct/{url}/alldata", directUrl).param("lang", "de"))).doesNotContain("(German) " + COMMENT);
    }

    @Test
    void translatingACommentRespectsTheRightsToOpenTheAssessment() throws Exception {
        String url = "/assessment/" + assessmentId + "/control/" + control1 + "/comment-translation";
        mockMvc.perform(post(url).with(OUTSIDER).with(csrf())).andExpect(status().isForbidden());
        assertThat(ai.calls.get()).as("nothing was sent").isZero();
        // a control without a comment, an unknown control
        mockMvc.perform(post("/assessment/" + assessmentId + "/control/" + control2 + "/comment-translation").with(ADMIN).with(csrf())).andExpect(status().isBadRequest());
        mockMvc.perform(post("/assessment/" + assessmentId + "/control/987654/comment-translation").with(ADMIN).with(csrf())).andExpect(status().isBadRequest());
        assertThat(ai.calls.get()).isZero();
    }

    // ---- general configuration ---------------------------------------------------------------------------------------

    @Test
    void enablingAContentLanguageInTheGeneralConfigurationTranslatesExistingContentInTheBackground() throws Exception {
        mockMvc.perform(post("/config/general").with(ASSESSOR).with(csrf()).contentType(MediaType.APPLICATION_JSON).content("{\"contentLanguages\":[\"cs\"]}"))
                .andExpect(status().isForbidden());
        assertThat(contentLanguages.enabled()).isEmpty();

        String body = mockMvc.perform(post("/config/general").with(ADMIN).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"contentLanguages\":[\"cs\",\"zz\"]}"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat(json(body).get("contentLanguages")).extracting(JsonNode::asText).containsExactly("cs");
        await(() -> rows.count() == 11, 15_000);
        assertThat(rows.findAll()).allMatch(r -> "cs".equals(r.getLanguage()));
        assertThat(ai.promptsContaining("Password policy")).isNotEmpty();
        assertThat(contentLanguages.enabled()).containsExactly("cs");
        String page = text(get("/config/general").with(ADMIN));
        assertThat(page).contains("data-content-language").contains("value=\"cs\"");
        // a payload without the setting leaves it as it is
        mockMvc.perform(post("/config/general").with(ADMIN).with(csrf()).contentType(MediaType.APPLICATION_JSON).content("{\"sessionTimeoutMinutes\":30}"))
                .andExpect(status().isOk());
        assertThat(contentLanguages.enabled()).containsExactly("cs");
        // an enabled language is looked up for every catalog: the direct view shows the translations
        assertThat(json(text(get("/assessment-direct/{url}/alldata", directUrl).param("lang", "cs"))).get("translation").get("count").asInt()).isEqualTo(5);
    }

    @Test
    void theCatalogEditorKeepsTheSourceLanguageOfTheForm() throws Exception {
        mockMvc.perform(post("/security-catalog/edit").with(ADMIN).with(csrf())
                        .param("id", catalogId.toString()).param("name", "Web catalog").param("description", "A catalog for the web tests")
                        .param("revision", "1.0").param("headline", "Please answer every control")
                        .param("maturityModelId", String.valueOf(catalogRepository.findById(catalogId).orElseThrow().getMaturityModel().getId()))
                        .param("securityControls", control1.toString(), control2.toString())
                        .param("sourceLanguage", "de"))
                .andExpect(status().is3xxRedirection());
        assertThat(catalogRepository.findById(catalogId).orElseThrow().getSourceLanguage()).isEqualTo("de");
        // a form without the field (older clients, other callers) leaves it alone
        mockMvc.perform(post("/security-catalog/edit").with(ADMIN).with(csrf())
                        .param("id", catalogId.toString()).param("name", "Web catalog").param("description", "A catalog for the web tests")
                        .param("revision", "1.0").param("headline", "Please answer every control")
                        .param("maturityModelId", String.valueOf(catalogRepository.findById(catalogId).orElseThrow().getMaturityModel().getId()))
                        .param("securityControls", control1.toString(), control2.toString()))
                .andExpect(status().is3xxRedirection());
        assertThat(catalogRepository.findById(catalogId).orElseThrow().getSourceLanguage()).isEqualTo("de");
        String editor = text(get("/security-catalog/edit").param("id", catalogId.toString()).with(ADMIN));
        assertThat(editor).contains("name=\"sourceLanguage\"").contains("/translations");
        mockMvc.perform(post("/security-catalog/edit").with(ADMIN).with(csrf())
                        .param("id", catalogId.toString()).param("name", "Web catalog").param("description", "A catalog for the web tests")
                        .param("revision", "1.0").param("headline", "Please answer every control")
                        .param("maturityModelId", String.valueOf(catalogRepository.findById(catalogId).orElseThrow().getMaturityModel().getId()))
                        .param("securityControls", control1.toString(), control2.toString()).param("sourceLanguage", ""))
                .andExpect(status().is3xxRedirection());
        assertThat(catalogRepository.findById(catalogId).orElseThrow().getSourceLanguage()).isNull();
    }
}
