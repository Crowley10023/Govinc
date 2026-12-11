package com.govinc.assessment;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.govinc.assessment.docimport.DocumentAnalyzer;
import com.govinc.catalog.SecurityCatalog;
import com.govinc.catalog.SecurityCatalogRepository;
import com.govinc.catalog.SecurityControl;
import com.govinc.catalog.SecurityControlRepository;
import com.govinc.maturity.MaturityAnswer;
import com.govinc.maturity.MaturityAnswerRepository;
import com.govinc.maturity.MaturityModel;
import com.govinc.maturity.MaturityModelRepository;
import com.govinc.user.Role;
import com.govinc.user.User;
import com.govinc.user.UserRepository;
import com.govinc.util.OpenAIUtil;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.TestMethodOrder;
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

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.function.Function;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Web flow of the AI document import with a scripted AI provider: background job, result, apply rules, access. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureMockMvc
@ActiveProfiles("test")
// own in-memory database: a context closed by another test class must not drop the tables of this one
@org.springframework.test.context.TestPropertySource(properties = "spring.datasource.url=jdbc:h2:mem:importjob;DB_CLOSE_DELAY=-1;DB_CLOSE_ON_EXIT=false;NON_KEYWORDS=USER,VALUE")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class AssessmentImportJobTest {

    @Autowired private MockMvc mockMvc;
    @Autowired private UserRepository userRepository;
    @Autowired private MaturityAnswerRepository maturityAnswerRepository;
    @Autowired private MaturityModelRepository maturityModelRepository;
    @Autowired private SecurityControlRepository controlRepository;
    @Autowired private SecurityCatalogRepository catalogRepository;
    @Autowired private AssessmentRepository assessmentRepository;
    @Autowired private AssessmentImportService importService;
    @MockBean private OpenAIUtil openAIUtil;

    private final ObjectMapper mapper = new ObjectMapper();
    private Long assessmentId;
    private Long answerPartly;
    private Long answerFull;
    private List<Long> controlIds;

    private static final RequestPostProcessor ADMIN = user("admin").roles("ADMIN");

    @BeforeAll
    void setUp() {
        if (userRepository.findByEmail("admin@example.com").isEmpty()) {
            User admin = new User("admin", "", "admin@example.com");
            admin.setRole(Role.ADMIN);
            userRepository.save(admin);
        }
        User outsider = new User("Olaf", "Outsider", "outsider@local");
        outsider.setRole(Role.ASSESSMENT_DELEGATE);
        userRepository.save(outsider);

        MaturityAnswer none = new MaturityAnswer("Not implemented", "Nothing in place");
        none.setRating(0);
        none = maturityAnswerRepository.save(none);
        MaturityAnswer partly = new MaturityAnswer("Partly implemented", "Some practice");
        partly.setRating(50);
        partly = maturityAnswerRepository.save(partly);
        MaturityAnswer full = new MaturityAnswer("Implemented", "Fully in place");
        full.setRating(100);
        full = maturityAnswerRepository.save(full);
        answerPartly = partly.getId();
        answerFull = full.getId();
        MaturityModel model = new MaturityModel();
        model.setName("Import test model");
        model.setMaturityAnswers(new LinkedHashSet<>(List.of(none, partly, full)));
        model = maturityModelRepository.save(model);

        List<SecurityControl> controls = List.of(
                controlRepository.save(new SecurityControl("Password policy", "Rules for passwords", "IMP-1")),
                controlRepository.save(new SecurityControl("Backup", "Backups are made and tested", "IMP-2")),
                controlRepository.save(new SecurityControl("Visitor management", "Visitors are registered", "IMP-3")));
        controlIds = controls.stream().map(SecurityControl::getId).toList();
        SecurityCatalog catalog = new SecurityCatalog();
        catalog.setName("Import test catalog");
        catalog.setRevision("1.0");
        catalog.setMaturityModel(model);
        catalog.setSecurityControls(new LinkedHashSet<>(controls));
        catalog = catalogRepository.save(catalog);
        assessmentId = assessmentRepository.save(new Assessment(catalog, LocalDate.now(), "Import test assessment", AssessmentStatus.OPEN)).getId();

    }

    /** The mock is reset after every test (MockBean), so the scripted provider is installed per test. */
    private void ai(Function<String, String> script) {
        when(openAIUtil.askAI(anyString(), anyBoolean())).thenAnswer(invocation -> script.apply(invocation.getArgument(0)));
    }

    private String answerAll(String prompt, Map<Long, Object[]> perControl) {
        JSONArray array = new JSONArray();
        Matcher m = Pattern.compile("(?m)^- id=(\\d+) \\|").matcher(prompt);
        while (m.find()) {
            long id = Long.parseLong(m.group(1));
            Object[] v = perControl.getOrDefault(id, new Object[] { null, 0.0, false, "" });
            JSONObject o = new JSONObject();
            o.put("controlId", id);
            o.put("answerId", v[0] == null ? JSONObject.NULL : v[0]);
            o.put("confidence", v[1]);
            o.put("covered", v[2]);
            o.put("comment", v[3]);
            o.put("source", "Section 1");
            o.put("quote", "");
            array.put(o);
        }
        return array.toString();
    }

    private String upload(String text) throws Exception {
        MockMultipartFile file = new MockMultipartFile("file", "policy.txt", "text/plain", text.getBytes(StandardCharsets.UTF_8));
        String body = mockMvc.perform(multipart("/assessment/{id}/import/upload", assessmentId).file(file).with(csrf()).with(ADMIN))
                .andExpect(status().isAccepted()).andReturn().getResponse().getContentAsString();
        JsonNode json = mapper.readTree(body);
        assertThat(json.get("async").asBoolean()).isTrue();
        return json.get("jobId").asText();
    }

    private JsonNode waitFor(String jobId, String... states) throws Exception {
        for (int i = 0; i < 100; i++) {
            JsonNode job = mapper.readTree(mockMvc.perform(get("/assessment/{id}/import/jobs/{job}", assessmentId, jobId).with(ADMIN))
                    .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
            if (List.of(states).contains(job.get("state").asText())) return job;
            Thread.sleep(100);
        }
        throw new AssertionError("job " + jobId + " did not reach " + List.of(states));
    }

    private JsonNode apply(boolean overwrite, String items) throws Exception {
        String body = mockMvc.perform(post("/assessment/{id}/import/apply", assessmentId).with(csrf()).with(ADMIN)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"overwrite\":" + overwrite + ",\"items\":" + items + "}"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        return mapper.readTree(body);
    }

    @Test @Order(1)
    void uploadRunsAsBackgroundJobAndWritesTheResultWithCommentsAndSummary() throws Exception {
        ai(prompt -> answerAll(prompt, Map.of(
                controlIds.get(0), new Object[] { answerFull, 0.9, true, "Section 4 defines the password rules." },
                controlIds.get(1), new Object[] { answerPartly, 0.45, true, "Backups are mentioned in section 7." })));

        String jobId = upload("Policy text. ".repeat(2_000));
        JsonNode job = waitFor(jobId, "DONE");

        // CR-008: the run writes directly (no review table); the result list replaces the proposals
        assertThat(job.get("percent").asInt()).isEqualTo(100);
        JsonNode summary = job.get("summary");
        assertThat(summary.get("total").asInt()).isEqualTo(3);
        assertThat(summary.get("answerChanged").asInt()).isEqualTo(1);
        assertThat(summary.get("commentUpdated").asInt()).isEqualTo(1);
        assertThat(summary.get("unchanged").asInt()).isEqualTo(1);
        assertThat(summary.get("failed").asInt()).isZero();
        assertThat(job.get("results")).hasSize(3);
        for (JsonNode result : job.get("results")) {
            if (result.get("controlReference").asText().equals("IMP-3")) {
                assertThat(result.get("status").asText()).isEqualTo("UNCHANGED");
                assertThat(result.get("reason").asText()).isEqualTo("NOT_COVERED");
                assertThat(result.get("written").asBoolean()).isFalse();
            } else {
                assertThat(result.get("written").asBoolean()).isTrue();
                assertThat(result.get("logNote").asText()).isNotBlank();
            }
        }
        assertThat(importService.existingOf(assessmentId).get(controlIds.get(0)).answerId()).isEqualTo(answerFull);
        assertThat(importService.existingOf(assessmentId).get(controlIds.get(0)).comment()).startsWith("Section 4 defines the password rules.");

        // leave the assessment as it was for the apply tests below
        mockMvc.perform(post("/assessment/{id}/import/jobs/{job}/undo", assessmentId, jobId).with(csrf()).with(ADMIN)).andExpect(status().isOk());
        assertThat(importService.existingOf(assessmentId)).isEmpty();
    }

    @Test @Order(2)
    void otherUsersCannotSeeOrCancelTheJob() throws Exception {
        ai(prompt -> answerAll(prompt, Map.of()));
        String jobId = upload("Some text.");
        waitFor(jobId, "DONE");
        mockMvc.perform(get("/assessment/{id}/import/jobs/{job}", assessmentId, jobId).with(user("outsider").roles("ASSESSMENT_DELEGATE")))
                .andExpect(status().isNotFound());
        mockMvc.perform(post("/assessment/{id}/import/jobs/{job}/cancel", assessmentId, jobId).with(csrf()).with(user("outsider").roles("ASSESSMENT_DELEGATE")))
                .andExpect(status().isNotFound());
        mockMvc.perform(get("/assessment/{id}/import/jobs/{job}", assessmentId, "unknown-job").with(ADMIN)).andExpect(status().isNotFound());
    }

    @Test @Order(3)
    void applyKeepsExistingAnswersAndCommentsUnlessOverwriteIsChosen() throws Exception {
        Long first = controlIds.get(0);
        // empty control: answer and comment are written
        JsonNode written = apply(false, "[{\"controlId\":" + first + ",\"answerId\":" + answerPartly + ",\"comment\":\"First comment\"}]");
        assertThat(written.get("written").asInt()).isEqualTo(1);
        assertThat(written.get("comments").asInt()).isEqualTo(1);
        DocumentAnalyzer.Existing existing = importService.existingOf(assessmentId).get(first);
        assertThat(existing.answerId()).isEqualTo(answerPartly);
        assertThat(existing.comment()).isEqualTo("First comment");

        // default: the filled control is left alone
        JsonNode kept = apply(false, "[{\"controlId\":" + first + ",\"answerId\":" + answerFull + ",\"comment\":\"Second comment\"}]");
        assertThat(kept.get("written").asInt()).isZero();
        assertThat(kept.get("kept").asInt()).isEqualTo(1);
        existing = importService.existingOf(assessmentId).get(first);
        assertThat(existing.answerId()).isEqualTo(answerPartly);
        assertThat(existing.comment()).isEqualTo("First comment");

        // explicit choice: replaced
        JsonNode replaced = apply(true, "[{\"controlId\":" + first + ",\"answerId\":" + answerFull + ",\"comment\":\"Second comment\"}]");
        assertThat(replaced.get("written").asInt()).isEqualTo(1);
        existing = importService.existingOf(assessmentId).get(first);
        assertThat(existing.answerId()).isEqualTo(answerFull);
        assertThat(existing.comment()).isEqualTo("Second comment");
    }

    @Test @Order(4)
    void aRowWithoutAnswerAppliesOnlyItsCommentAndLongCommentsAreCutWithAnEllipsis() throws Exception {
        Long second = controlIds.get(1);
        String huge = "x".repeat(12_000);
        JsonNode result = apply(false, "[{\"controlId\":" + second + ",\"answerId\":null,\"comment\":\"" + huge + "\"}]");
        assertThat(result.get("written").asInt()).isZero();
        assertThat(result.get("comments").asInt()).isEqualTo(1);
        DocumentAnalyzer.Existing existing = importService.existingOf(assessmentId).get(second);
        assertThat(existing.answerId()).isNull();
        assertThat(existing.comment()).hasSize(10_000).endsWith("…");
    }

    @Test @Order(5)
    void aFailingProviderIsReportedAsFailureNotAsNotCovered() throws Exception {
        ai(prompt -> "<<this is not json>>");
        JsonNode job = waitFor(upload("Some text."), "FAILED");
        assertThat(job.get("errorCode").asText()).isEqualTo("ALL_FAILED");
        assertThat(job.get("error").asText()).contains("None of the 3 controls");
        assertThat(job.has("proposals")).isFalse();
    }

    @Test @Order(6)
    void anUnconfiguredProviderIsExplained() throws Exception {
        ai(prompt -> "No AI provider configured. Please configure a provider in AI settings.");
        JsonNode job = waitFor(upload("Some text."), "FAILED");
        assertThat(job.get("errorCode").asText()).isEqualTo("AI_NOT_CONFIGURED");
        assertThat(job.get("error").asText()).contains("No AI provider is configured");
    }

    @Test @Order(7)
    void unreadableFilesFailWithAPlainMessage() throws Exception {
        MockMultipartFile file = new MockMultipartFile("file", "broken.docx", "application/octet-stream", "not a word file".getBytes(StandardCharsets.UTF_8));
        String body = mockMvc.perform(multipart("/assessment/{id}/import/upload", assessmentId).file(file).with(csrf()).with(ADMIN))
                .andExpect(status().isAccepted()).andReturn().getResponse().getContentAsString();
        JsonNode job = waitFor(mapper.readTree(body).get("jobId").asText(), "FAILED");
        assertThat(job.get("errorCode").asText()).isEqualTo("UNREADABLE");
        assertThat(job.get("error").asText()).contains("not a readable Word document");
    }

    @Test @Order(8)
    void aRunningAnalysisCanBeCancelled() throws Exception {
        ai(prompt -> {
            try { Thread.sleep(1_500); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
            return answerAll(prompt, Map.of());
        });
        String jobId = upload("Some text.");
        mockMvc.perform(post("/assessment/{id}/import/jobs/{job}/cancel", assessmentId, jobId).with(csrf()).with(ADMIN)).andExpect(status().isOk());
        JsonNode job = waitFor(jobId, "CANCELLED");
        assertThat(job.has("proposals")).isFalse();
    }
}
