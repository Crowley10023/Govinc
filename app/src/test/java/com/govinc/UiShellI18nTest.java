package com.govinc;

import com.govinc.assessment.Assessment;
import com.govinc.assessment.AssessmentRepository;
import com.govinc.assessment.AssessmentStatus;
import com.govinc.governance.GovernanceTask;
import com.govinc.governance.GovernanceTaskRepository;
import com.govinc.governance.TaskStatus;
import com.govinc.user.Role;
import com.govinc.user.User;
import com.govinc.user.UserRepository;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import jakarta.servlet.http.Cookie;

import java.time.LocalDate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Verifies the GX navigation shell, landing page and UI language switching. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class UiShellI18nTest {

    @Autowired private MockMvc mockMvc;
    @Autowired private UserRepository userRepository;
    @Autowired private AssessmentRepository assessmentRepository;
    @Autowired private GovernanceTaskRepository governanceTaskRepository;

    private Assessment openAssessment;
    private Assessment reviewAssessment;
    private GovernanceTask overdueTask;

    @BeforeAll
    void setUp() {
        User admin = userRepository.findByEmail("admin@example.com").orElseGet(() -> {
            User created = new User("admin", "", "admin@example.com");
            created.setRole(Role.ADMIN);
            return userRepository.save(created);
        });

        openAssessment = new Assessment(null, LocalDate.now(), "UI shell open assessment", AssessmentStatus.OPEN);
        openAssessment.setCreatedBy(admin);
        openAssessment = assessmentRepository.save(openAssessment);

        reviewAssessment = new Assessment(null, LocalDate.now().minusDays(3), "UI shell review assessment", AssessmentStatus.REVIEW);
        reviewAssessment = assessmentRepository.save(reviewAssessment);

        overdueTask = new GovernanceTask();
        overdueTask.setTitle("UI shell overdue task");
        overdueTask.setStatus(TaskStatus.IN_PROGRESS);
        overdueTask.setAssignedUser(admin);
        overdueTask.setDueDate(LocalDate.now().minusDays(1));
        overdueTask = governanceTaskRepository.save(overdueTask);
    }

    @AfterAll
    void tearDown() {
        governanceTaskRepository.deleteById(overdueTask.getId());
        assessmentRepository.deleteById(openAssessment.getId());
        assessmentRepository.deleteById(reviewAssessment.getId());
    }

    /** A ?lang= choice is stored for the signed-in admin; reset it so the tests stay independent. */
    @AfterEach
    void resetAdminLanguage() {
        userRepository.findByEmail("admin@example.com").ifPresent(admin -> {
            admin.setPreferredLanguage(null);
            userRepository.save(admin);
        });
    }

    @Test
    @WithMockUser(username = "admin", roles = {"ADMIN"})
    void langParameter_isStoredAndWinsOverCookieAndAcceptLanguage() throws Exception {
        mockMvc.perform(get("/").param("lang", "de")).andExpect(status().isOk());
        assertThat(userRepository.findByEmail("admin@example.com").orElseThrow().getPreferredLanguage()).isEqualTo("de");

        String stored = mockMvc.perform(get("/").cookie(new Cookie("GOVINC_LANG", "en")).header("Accept-Language", "en-US"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(stored).contains("lang=\"de\"", "Startseite");

        String explicit = mockMvc.perform(get("/").param("lang", "en")).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertThat(explicit).contains("lang=\"en\"");
        assertThat(userRepository.findByEmail("admin@example.com").orElseThrow().getPreferredLanguage()).isEqualTo("en");
    }

    @Test
    @WithMockUser(username = "admin", roles = {"ADMIN"})
    void landing_rendersAssessmentRowsAndTasks() throws Exception {
        String html = mockMvc.perform(get("/").param("lang", "en"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();

        assertThat(html).contains("UI shell open assessment", "UI shell review assessment", "class=\"gx-row\"");
        assertThat(html).contains("data-status=\"REVIEW\"", "In review", "UI shell overdue task", "Overdue");
        assertThat(html).doesNotContain("??");
    }

    @Test
    @WithMockUser(username = "admin", roles = {"ADMIN"})
    void landing_rendersShellInEnglishByDefault() throws Exception {
        String html = mockMvc.perform(get("/").header("Accept-Language", "en-US"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();

        assertThat(html).contains("id=\"gxAppbar\"", "id=\"gxPalette\"", "id=\"gxAssessments\"");
        assertThat(html).contains("Security Framework", "Administration", "Welcome back");
        assertThat(html).doesNotContain("??");
    }

    @Test
    @WithMockUser(username = "admin", roles = {"ADMIN"})
    void langParameter_switchesToGermanAndSetsCookie() throws Exception {
        MvcResult result = mockMvc.perform(get("/").param("lang", "de"))
                .andExpect(status().isOk())
                .andReturn();

        String html = result.getResponse().getContentAsString();
        assertThat(html).contains("lang=\"de\"", "Startseite", "Sicherheitsrahmen", "Willkommen zurück");
        assertThat(html).doesNotContain("??");
        Cookie cookie = result.getResponse().getCookie("GOVINC_LANG");
        assertThat(cookie).isNotNull();
        assertThat(cookie.getValue()).isEqualTo("de");
    }

    @Test
    @WithMockUser(username = "admin", roles = {"ADMIN"})
    void langParameter_switchesToFrenchAndSetsCookie() throws Exception {
        MvcResult result = mockMvc.perform(get("/").param("lang", "fr"))
                .andExpect(status().isOk())
                .andReturn();

        String html = result.getResponse().getContentAsString();
        assertThat(html).contains("lang=\"fr\"", "Accueil", "Cadre de sécurité", "Bon retour", "Français");
        assertThat(html).doesNotContain("??");
        Cookie cookie = result.getResponse().getCookie("GOVINC_LANG");
        assertThat(cookie).isNotNull();
        assertThat(cookie.getValue()).isEqualTo("fr");
    }

    @Test
    @WithMockUser(username = "admin", roles = {"ADMIN"})
    void acceptLanguageFrench_isNegotiated() throws Exception {
        String html = mockMvc.perform(get("/").header("Accept-Language", "fr-FR,fr;q=0.9"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertThat(html).contains("lang=\"fr\"", "Cadre de sécurité");
    }

    @Test
    @WithMockUser(username = "admin", roles = {"ADMIN"})
    void unsupportedLanguage_fallsBackToEnglish() throws Exception {
        String html = mockMvc.perform(get("/").param("lang", "xx").header("Accept-Language", "it-IT"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertThat(html).contains("lang=\"en\"", "Security Framework");
    }

    @Test
    @WithMockUser(username = "admin", roles = {"ADMIN"})
    void legacyPage_marksActiveSection() throws Exception {
        String html = mockMvc.perform(get("/security-control/list"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertThat(html).containsPattern("class=\"gx-nav__link is-active\"[^>]*aria-controls=\"gx-menu-framework\"");
        assertThat(html).contains("href=\"/security-control/list\" aria-current=\"page\"");
    }
}
