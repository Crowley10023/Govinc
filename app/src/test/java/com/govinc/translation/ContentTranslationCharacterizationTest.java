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
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.http.MediaType;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import java.io.ByteArrayInputStream;
import java.time.LocalDate;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * CR-008 point 5, phase 0: characterization of the places that content translation changes, written before they were
 * changed: the direct-view data payload (texts of controls, domains, maturity answers and the catalog headline), the
 * Excel export of an assessment (domain, reference, name, description, answer, comment) and the import-time translation
 * endpoint ({@code POST /api/security-control/translate}: rights, validation, answer shape, "cached" flag). The payload
 * assertions pin what exists, so keys that content translation adds do not break them.
 */
@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:cr008_translation_char;DB_CLOSE_DELAY=-1;DB_CLOSE_ON_EXIT=false;NON_KEYWORDS=USER,VALUE")
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class ContentTranslationCharacterizationTest {

    @Autowired private MockMvc mockMvc;
    @Autowired private AssessmentRepository assessmentRepository;
    @Autowired private AssessmentDetailsService detailsService;
    @Autowired private AssessmentUrlsService urlsService;
    @Autowired private UserRepository userRepository;
    @Autowired private SecurityCatalogRepository catalogRepository;
    @Autowired private SecurityControlRepository controlRepository;
    @Autowired private SecurityControlDomainRepository domainRepository;
    @Autowired private MaturityAnswerRepository maturityAnswerRepository;
    @Autowired private MaturityModelRepository maturityModelRepository;
    @MockBean private OpenAIUtil openAIUtil;

    private final ObjectMapper mapper = new ObjectMapper();
    private Long assessmentId;
    private Long controlId;
    private Long domainId;
    private Long answerId;

    private static final RequestPostProcessor ADMIN = user("admin").roles("ADMIN");
    private static final RequestPostProcessor ASSESSOR = user("tr-assessor").roles("ASSESSOR");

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

        MaturityAnswer answer = new MaturityAnswer("Mostly implemented", "Most of it is in place");
        answer.setRating(75);
        answer = maturityAnswerRepository.save(answer);
        answerId = answer.getId();
        MaturityModel model = new MaturityModel();
        model.setName("Translation model");
        model.setMaturityAnswers(new LinkedHashSet<>(List.of(answer)));
        model = maturityModelRepository.save(model);
        SecurityControlDomain domain = domainRepository.save(new SecurityControlDomain("Access control", "Who may do what"));
        domainId = domain.getId();
        SecurityControl control = new SecurityControl("Password policy", "Passwords are long and unique.", "TR-1");
        control.setSecurityControlDomain(domain);
        control = controlRepository.save(control);
        controlId = control.getId();
        SecurityCatalog catalog = new SecurityCatalog();
        catalog.setName("Translation catalog");
        catalog.setRevision("1.0");
        catalog.setHeadline("Please answer every control");
        catalog.setMaturityModel(model);
        catalog.setSecurityControls(new LinkedHashSet<>(List.of(control)));
        catalog = catalogRepository.save(catalog);

        Assessment assessment = new Assessment(catalog, LocalDate.now(), "Translation assessment", AssessmentStatus.OPEN);
        assessmentId = assessmentRepository.save(assessment).getId();
        AssessmentDetails details = new AssessmentDetails();
        details.getAssessments().add(assessmentRepository.findById(assessmentId).orElseThrow());
        AssessmentControlAnswer given = new AssessmentControlAnswer(controlRepository.findById(controlId).orElseThrow(),
                maturityAnswerRepository.findById(answerId).orElseThrow());
        given.setComment("The policy is reviewed yearly.");
        details.getControlAnswers().add(given);
        detailsService.save(details);
    }

    @Test
    void directViewPayloadCarriesTheStoredTextsInTheBrowserLanguageToo() throws Exception {
        String url = urlsService.createOrReplaceUrl(assessmentId).getUrl();
        for (String language : List.of("en", "de")) {
            JsonNode json = mapper.readTree(mockMvc.perform(get("/assessment-direct/{url}/alldata", url).header("Accept-Language", language))
                    .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());

            assertThat(json.get("catalogHeadline").asText()).isEqualTo("Please answer every control");
            JsonNode control = json.get("controls").get(0);
            assertThat(control.get("id").asLong()).isEqualTo(controlId);
            assertThat(control.get("name").asText()).isEqualTo("Password policy");
            assertThat(control.get("detail").asText()).isEqualTo("Passwords are long and unique.");
            assertThat(control.get("domainId").asLong()).isEqualTo(domainId);
            JsonNode domain = json.get("securityControlDomains").get(0);
            assertThat(domain.get("name").asText()).isEqualTo("Access control");
            assertThat(domain.get("description").asText()).isEqualTo("Who may do what");
            JsonNode answer = json.get("maturityAnswers").get(0);
            assertThat(answer.get("id").asLong()).isEqualTo(answerId);
            assertThat(answer.get("answer").asText()).isEqualTo("Mostly implemented");
            assertThat(answer.get("description").asText()).isEqualTo("Most of it is in place");
            assertThat(answer.get("rating").asInt()).isEqualTo(75);
            // the answers are exchanged by text, so the text of a given answer is the stored one
            assertThat(json.get("controlAnswers").get(controlId.toString()).asText()).isEqualTo("Mostly implemented");
            assertThat(json.get("controlComments").get(controlId.toString()).asText()).isEqualTo("The policy is reviewed yearly.");
            assertThat(json.get("answerSummary").has("Mostly implemented")).isTrue();
        }
    }

    @Test
    void excelExportWritesDomainReferenceNameDescriptionAnswerAndComment() throws Exception {
        byte[] workbook = mockMvc.perform(get("/assessment/{id}/excel", assessmentId).with(ADMIN).header("Accept-Language", "en"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray();
        try (XSSFWorkbook wb = new XSSFWorkbook(new ByteArrayInputStream(workbook))) {
            Sheet sheet = wb.getSheetAt(0);
            DataFormatter fmt = new DataFormatter();
            Row data = null;
            for (Row row : sheet) {
                if ("Password policy".equals(fmt.formatCellValue(row.getCell(2)))) data = row;
            }
            assertThat(data).as("data row of the control").isNotNull();
            assertThat(fmt.formatCellValue(data.getCell(0))).isEqualTo("Access control");
            assertThat(fmt.formatCellValue(data.getCell(1))).isEqualTo("TR-1");
            assertThat(fmt.formatCellValue(data.getCell(3))).isEqualTo("Passwords are long and unique.");
            assertThat(fmt.formatCellValue(data.getCell(4))).isEqualTo("Mostly implemented");
            assertThat(fmt.formatCellValue(data.getCell(5))).isEqualTo("75");
            assertThat(fmt.formatCellValue(data.getCell(7))).isEqualTo("The policy is reviewed yearly.");
            assertThat(fmt.formatCellValue(sheet.getRow(0).getCell(1))).isEqualTo("Translation assessment");
            assertThat(fmt.formatCellValue(sheet.getRow(2).getCell(1))).isEqualTo("Translation catalog");
        }
    }

    @Test
    void importTimeTranslationIsRestrictedValidatedAndCachedAcrossIdenticalRequests() throws Exception {
        String body = "{\"language\":\"de\",\"name\":\"Password policy\",\"detail\":\"Long passwords.\",\"domain\":\"Access control\"}";
        mockMvc.perform(post("/api/security-control/translate").with(csrf()).with(ASSESSOR).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/api/security-control/translate").with(csrf()).with(ADMIN).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"x\"}"))
                .andExpect(status().isBadRequest());
        mockMvc.perform(post("/api/security-control/translate").with(csrf()).with(ADMIN).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"language\":\"de\"}"))
                .andExpect(status().isBadRequest());

        AtomicInteger aiCalls = new AtomicInteger();
        String answer = "{\"name\":\"Passwortrichtlinie\",\"detail\":\"Lange Passwoerter.\",\"domain\":\"Zugriffskontrolle\"}";
        when(openAIUtil.askAI(anyString())).thenAnswer(invocation -> { aiCalls.incrementAndGet(); return answer; });
        when(openAIUtil.askAI(anyString(), anyBoolean())).thenAnswer(invocation -> { aiCalls.incrementAndGet(); return answer; });

        JsonNode first = mapper.readTree(mockMvc.perform(post("/api/security-control/translate").with(csrf()).with(ADMIN)
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(first.get("success").asBoolean()).isTrue();
        assertThat(first.get("language").asText()).isEqualTo("de");
        assertThat(first.get("cached").asBoolean()).isFalse();
        assertThat(first.get("translated").get("name").asText()).isEqualTo("Passwortrichtlinie");
        assertThat(first.get("translated").get("detail").asText()).isEqualTo("Lange Passwoerter.");
        assertThat(first.get("translated").get("domain").asText()).isEqualTo("Zugriffskontrolle");
        int callsAfterFirst = aiCalls.get();
        assertThat(callsAfterFirst).isGreaterThanOrEqualTo(1);

        // lenient matching: case, surrounding and repeated blanks do not matter
        JsonNode second = mapper.readTree(mockMvc.perform(post("/api/security-control/translate").with(csrf()).with(ADMIN)
                        .contentType(MediaType.APPLICATION_JSON).content(body.replace("Password policy", "  password   POLICY ")))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(second.get("cached").asBoolean()).isTrue();
        assertThat(second.get("translated").get("name").asText()).isEqualTo("Passwortrichtlinie");
        assertThat(aiCalls.get()).as("the identical second request did not reach the AI").isEqualTo(callsAfterFirst);
    }
}
