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

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Characterization of the document import entry points (CR-008 phase 0), written before the upload / apply path was
 * changed for the multi-source update: rights, error answers, the Govinc Excel round trip and the single-file upload
 * contract (field name {@code file}). {@link AssessmentImportJobTest} covers the background job and the apply rules.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureMockMvc
@ActiveProfiles("test")
@org.springframework.test.context.TestPropertySource(properties = "spring.datasource.url=jdbc:h2:mem:importchar;DB_CLOSE_DELAY=-1;DB_CLOSE_ON_EXIT=false;NON_KEYWORDS=USER,VALUE")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class AssessmentImportCharacterizationTest {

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
    private Long noCatalogAssessmentId;
    private Long answerPartly;
    private List<Long> controlIds;

    private static final RequestPostProcessor ADMIN = user("admin").roles("ADMIN");
    private static final RequestPostProcessor OUTSIDER = user("outsider").roles("ASSESSMENT_DELEGATE");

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
        MaturityModel model = new MaturityModel();
        model.setName("Characterization model");
        model.setMaturityAnswers(new LinkedHashSet<>(List.of(none, partly, full)));
        model = maturityModelRepository.save(model);

        List<SecurityControl> controls = List.of(
                controlRepository.save(new SecurityControl("Password policy", "Rules for passwords", "CH-1")),
                controlRepository.save(new SecurityControl("Backup", "Backups are made and tested", "CH-2")));
        controlIds = controls.stream().map(SecurityControl::getId).toList();
        SecurityCatalog catalog = new SecurityCatalog();
        catalog.setName("Characterization catalog");
        catalog.setRevision("1.0");
        catalog.setMaturityModel(model);
        catalog.setSecurityControls(new LinkedHashSet<>(controls));
        catalog = catalogRepository.save(catalog);
        assessmentId = assessmentRepository.save(new Assessment(catalog, LocalDate.now(), "Characterization assessment", AssessmentStatus.OPEN)).getId();

        SecurityCatalog bare = new SecurityCatalog();
        bare.setName("Catalog without maturity model");
        bare.setRevision("1.0");
        bare = catalogRepository.save(bare);
        noCatalogAssessmentId = assessmentRepository.save(new Assessment(bare, LocalDate.now(), "No model", AssessmentStatus.OPEN)).getId();
    }

    private MockMultipartFile text(String name, String content) {
        return new MockMultipartFile("file", name, "text/plain", content.getBytes(StandardCharsets.UTF_8));
    }

    @Test @Order(1)
    void uploadAndApplyAreForbiddenForUsersWhoCannotAnswerTheAssessment() throws Exception {
        mockMvc.perform(multipart("/assessment/{id}/import/upload", assessmentId).file(text("a.txt", "Some policy.")).with(csrf()).with(OUTSIDER))
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/assessment/{id}/import/apply", assessmentId).with(csrf()).with(OUTSIDER)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"items\":[]}"))
                .andExpect(status().isForbidden());
    }

    @Test @Order(2)
    void mutatingEndpointsRequireTheCsrfToken() throws Exception {
        int upload = mockMvc.perform(multipart("/assessment/{id}/import/upload", assessmentId).file(text("a.txt", "Some policy.")).with(ADMIN))
                .andReturn().getResponse().getStatus();
        int apply = mockMvc.perform(post("/assessment/{id}/import/apply", assessmentId).with(ADMIN)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"items\":[]}"))
                .andReturn().getResponse().getStatus();
        // rejected by the CSRF filter (answered with a redirect or 403, never a success)
        assertThat(List.of(upload, apply)).allMatch(code -> code == 302 || code == 403);
    }

    @Test @Order(3)
    void unknownAssessmentEmptyFileAndCatalogWithoutModelAreRejectedWithAMessage() throws Exception {
        mockMvc.perform(multipart("/assessment/{id}/import/upload", 987654L).file(text("a.txt", "Some policy.")).with(csrf()).with(ADMIN))
                .andExpect(status().is4xxClientError());
        mockMvc.perform(multipart("/assessment/{id}/import/upload", assessmentId).file(text("empty.txt", "")).with(csrf()).with(ADMIN))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("No file uploaded."));
        mockMvc.perform(multipart("/assessment/{id}/import/upload", noCatalogAssessmentId).file(text("a.txt", "Some policy.")).with(csrf()).with(ADMIN))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("Assessment has no catalog or maturity model attached."));
    }

    @Test @Order(4)
    void applyWithoutItemsIsRejected() throws Exception {
        mockMvc.perform(post("/assessment/{id}/import/apply", assessmentId).with(csrf()).with(ADMIN)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"items\":[]}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("No items to apply."));
    }

    @Test @Order(5)
    void theGovincExcelExportIsWrittenBackDirectlyWithoutAnAiJob() throws Exception {
        Long first = controlIds.get(0);
        mockMvc.perform(post("/assessment/{id}/import/apply", assessmentId).with(csrf()).with(ADMIN)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"overwrite\":true,\"items\":[{\"controlId\":" + first + ",\"answerId\":" + answerPartly + ",\"comment\":\"Characterized comment\"}]}"))
                .andExpect(status().isOk());

        byte[] workbook = mockMvc.perform(get("/assessment/{id}/excel", assessmentId).with(ADMIN))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray();
        MockMultipartFile upload = new MockMultipartFile("file", "assessment.xlsx",
                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", workbook);
        JsonNode body = mapper.readTree(mockMvc.perform(multipart("/assessment/{id}/import/upload", assessmentId).file(upload).with(csrf()).with(ADMIN))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());

        assertThat(body.get("ok").asBoolean()).isTrue();
        assertThat(body.get("directApply").asBoolean()).isTrue();
        assertThat(body.has("jobId")).isFalse();
        assertThat(body.get("matched").asInt()).isGreaterThanOrEqualTo(1);
        assertThat(body.get("written").asInt()).isGreaterThanOrEqualTo(1);
        DocumentAnalyzer.Existing existing = importService.existingOf(assessmentId).get(first);
        assertThat(existing.answerId()).isEqualTo(answerPartly);
        assertThat(existing.comment()).isEqualTo("Characterized comment");
    }

    @Test @Order(6)
    void aDocumentUploadAnswersWithAJobIdAndTheFileName() throws Exception {
        org.mockito.Mockito.when(openAIUtil.askAI(org.mockito.ArgumentMatchers.anyString(), org.mockito.ArgumentMatchers.anyBoolean()))
                .thenReturn("[]");
        JsonNode body = mapper.readTree(mockMvc.perform(multipart("/assessment/{id}/import/upload", assessmentId).file(text("policy.txt", "Some policy.")).with(csrf()).with(ADMIN))
                .andExpect(status().isAccepted()).andReturn().getResponse().getContentAsString());
        assertThat(body.get("async").asBoolean()).isTrue();
        assertThat(body.get("directApply").asBoolean()).isFalse();
        assertThat(body.get("jobId").asText()).isNotBlank();
        assertThat(body.get("fileName").asText()).isEqualTo("policy.txt");
        assertThat(body.get("totalControls").asInt()).isEqualTo(2);
    }
}
