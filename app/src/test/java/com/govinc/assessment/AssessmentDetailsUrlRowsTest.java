package com.govinc.assessment;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.govinc.catalog.SecurityCatalog;
import com.govinc.catalog.SecurityCatalogRepository;
import com.govinc.entity.GeneralConfig;
import com.govinc.maturity.MaturityAnswer;
import com.govinc.maturity.MaturityAnswerRepository;
import com.govinc.maturity.MaturityModel;
import com.govinc.maturity.MaturityModelRepository;
import com.govinc.repository.GeneralConfigRepository;
import com.govinc.service.GeneralConfigService;
import com.govinc.user.Role;
import com.govinc.user.User;
import com.govinc.user.UserRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.TestMethodOrder;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDate;
import java.util.LinkedHashSet;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** CR-007 C7-12: internal and external URL (absolute, configured external access URL) in the assessment details. */
@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:cr007_urlrows;DB_CLOSE_DELAY=-1;DB_CLOSE_ON_EXIT=false;NON_KEYWORDS=USER,VALUE")
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class AssessmentDetailsUrlRowsTest {

    private static final RequestPostProcessor ADMIN = user("c7-admin").roles("ADMIN");

    @Autowired private MockMvc mockMvc;
    @Autowired private UserRepository userRepository;
    @Autowired private SecurityCatalogRepository catalogRepository;
    @Autowired private MaturityAnswerRepository maturityAnswerRepository;
    @Autowired private MaturityModelRepository maturityModelRepository;
    @Autowired private AssessmentRepository assessmentRepository;
    @Autowired private GeneralConfigRepository generalConfigRepository;
    @Autowired private GeneralConfigService generalConfigService;
    @Autowired private PlatformTransactionManager transactionManager;

    private final ObjectMapper mapper = new ObjectMapper();
    private Long assessmentId;

    @BeforeAll
    void setUp() {
        User admin = new User("c7-admin", "c7-admin", "c7-admin@local");
        admin.setRole(Role.ADMIN);
        userRepository.save(admin);
        User delegate = new User("c7-delegate", "c7-delegate", "c7-delegate@local");
        delegate.setRole(Role.ASSESSMENT_DELEGATE);
        userRepository.save(delegate);

        MaturityAnswer answer = new MaturityAnswer("Implemented", "In place");
        answer.setRating(100);
        answer = maturityAnswerRepository.save(answer);
        MaturityModel model = new MaturityModel();
        model.setName("URL rows model");
        model.setMaturityAnswers(new LinkedHashSet<>(List.of(answer)));
        model = maturityModelRepository.save(model);
        SecurityCatalog catalog = new SecurityCatalog();
        catalog.setName("URL rows catalog");
        catalog.setRevision("1.0");
        catalog.setMaturityModel(model);
        catalog = catalogRepository.save(catalog);
        assessmentId = assessmentRepository.save(
                new Assessment(catalog, LocalDate.now(), "URL rows assessment", AssessmentStatus.OPEN)).getId();
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            Assessment assessment = assessmentRepository.findById(assessmentId).orElseThrow();
            assessment.getUsers().add(userRepository.findByEmail("c7-delegate@local").orElseThrow());
        });
    }

    @AfterEach
    void resetExternalAccessUrl() {
        setExternalAccessUrl(null);
    }

    private void setExternalAccessUrl(String value) {
        GeneralConfig config = generalConfigService.getOrCreate();
        config.setExternalAccessUrl(value);
        generalConfigRepository.save(config);
    }

    private String details(RequestPostProcessor who) throws Exception {
        return mockMvc.perform(get("/assessment/{id}", assessmentId).with(who))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
    }

    private String createUrl() throws Exception {
        String body = mockMvc.perform(post("/assessment/{id}/create-url", assessmentId).with(csrf()).with(ADMIN))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        return mapper.readTree(body).get("externalUrl").asText();
    }

    @Test
    @Order(1)
    void internalUrlIsAbsoluteAndNoExternalUrlIsShownBeforeItExists() throws Exception {
        String html = details(ADMIN);
        assertThat(html).contains("id=\"assessment-internal-url-link\"");
        assertThat(html).contains("href=\"http://localhost/assessment/" + assessmentId + "\"");
        assertThat(html).contains("id=\"assessment-url-none\"");
        assertThat(html).doesNotContain("/assessment-direct/");
    }

    @Test
    @Order(2)
    void externalUrlUsesTheConfiguredExternalAccessUrlOtherwiseTheRequestBaseUrl() throws Exception {
        String fallback = createUrl();
        assertThat(fallback).startsWith("http://localhost/assessment-direct/");
        assertThat(details(ADMIN)).contains("href=\"" + fallback + "\"");

        setExternalAccessUrl("https://external.example.com/govinc/");
        String external = createUrl();
        String token = external.substring(external.lastIndexOf('/') + 1);
        assertThat(external).isEqualTo("https://external.example.com/govinc/assessment-direct/" + token);
        String html = details(ADMIN);
        assertThat(html).contains("href=\"" + external + "\"");
        assertThat(html).contains("id=\"assessment-url-expiry-value\"");
        assertThat(html).doesNotContain("href=\"http://localhost/assessment-direct/");
    }

    @Test
    @Order(3)
    void externalUrlIsNotShownToNonManagers() throws Exception {
        createUrl();
        String html = details(user("c7-delegate").roles("ASSESSMENT_DELEGATE"));
        assertThat(html).contains("id=\"assessment-internal-url-link\"");
        assertThat(html).doesNotContain("assessment-direct/").doesNotContain("id=\"assessment-url-link\"");
    }

    /** C7-71: the configured URL ends up as a link target, so only http(s) may ever be rendered. */
    @Test
    @Order(4)
    void aNonHttpExternalAccessUrlIsRejectedWhenSavedAndNeverRenderedWhenStored() throws Exception {
        for (String evil : List.of("javascript:alert(1)//", "data:text/html,<script>alert(1)</script>", "//evil.example.com", "ftp://x.example.com")) {
            mockMvc.perform(post("/config/external-access").with(csrf()).with(ADMIN)
                            .contentType("application/json")
                            .content(mapper.writeValueAsString(java.util.Map.of("externalAccessUrl", evil))))
                    .andExpect(status().isBadRequest());
        }
        assertThat(generalConfigService.getExternalAccessUrl()).isEmpty();

        // an old value stored before the check existed is ignored
        setExternalAccessUrl("javascript:alert(1)//");
        generalConfigService.refresh();
        assertThat(generalConfigService.getExternalAccessUrl()).isEmpty();
        String external = createUrl();
        assertThat(external).startsWith("http://localhost/assessment-direct/");
        assertThat(details(ADMIN)).doesNotContain("javascript:alert");

        mockMvc.perform(post("/config/external-access").with(csrf()).with(ADMIN)
                        .contentType("application/json")
                        .content("{\"externalAccessUrl\":\"HTTPS://External.example.com/govinc\"}"))
                .andExpect(status().isOk());
    }

    @Test
    @Order(5)
    void internalUrlBuildingIgnoresTrailingSlashesAndMissingBase() {
        assertThat(generalConfigService.buildInternalAssessmentUrl(7L, "https://gov.example.com/")).isEqualTo("https://gov.example.com/assessment/7");
        assertThat(generalConfigService.buildInternalAssessmentUrl(7L, null)).isEqualTo("/assessment/7");
    }
}
