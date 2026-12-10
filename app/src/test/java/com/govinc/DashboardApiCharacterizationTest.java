package com.govinc;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.govinc.assessment.Assessment;
import com.govinc.assessment.AssessmentControlAnswer;
import com.govinc.assessment.AssessmentControlAnswerRepository;
import com.govinc.assessment.AssessmentRepository;
import com.govinc.assessment.AssessmentStatus;
import com.govinc.catalog.SecurityCatalog;
import com.govinc.catalog.SecurityCatalogRepository;
import com.govinc.catalog.SecurityControl;
import com.govinc.catalog.SecurityControlRepository;
import com.govinc.maturity.MaturityAnswer;
import com.govinc.maturity.MaturityAnswerRepository;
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

import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * CR-007 C7-04 / C7-50: characterization of the {@code GET /api/dashboard} response for fixed data (created
 * relative to today so the 12 month window is stable). The per-catalog KPIs of CR-007 point 4 are the new block
 * {@code catalogKpis} (see {@link CatalogKpiStatisticsTest}); the existing fields are unchanged. Access: since C7-50 only
 * roles that pass {@code canAccessStatistics()} may read the API (before: every authenticated user).
 */
@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:cr007_dashboard;DB_CLOSE_DELAY=-1;DB_CLOSE_ON_EXIT=false;NON_KEYWORDS=USER,VALUE")
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class DashboardApiCharacterizationTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    @Autowired private MockMvc mockMvc;
    @Autowired private AssessmentRepository assessmentRepository;
    @Autowired private AssessmentControlAnswerRepository answerRepository;
    @Autowired private SecurityCatalogRepository catalogRepository;
    @Autowired private SecurityControlRepository controlRepository;
    @Autowired private MaturityAnswerRepository maturityAnswerRepository;
    @Autowired private UserRepository userRepository;

    private final LocalDate today = LocalDate.now();
    private Long catalogAId;
    private Long catalogBId;

    private Long assessment(String name, SecurityCatalog catalog, int monthsAgo, AssessmentStatus status) {
        Assessment assessment = new Assessment();
        assessment.setName(name);
        assessment.setSecurityCatalog(catalog);
        assessment.setCreationDate(today.minusMonths(monthsAgo));
        assessment.setStatus(status);
        return assessmentRepository.save(assessment).getId();
    }

    @BeforeAll
    void setUp() {
        User admin = new User("c7-dash-admin", "c7-dash-admin", "c7-dash-admin@local");
        admin.setRole(Role.ADMIN);
        userRepository.save(admin);
        User assessor = new User("c7-dash-assessor", "c7-dash-assessor", "c7-dash-assessor@local");
        assessor.setRole(Role.ASSESSOR);
        userRepository.save(assessor);
        User ism = new User("c7-dash-ism", "c7-dash-ism", "c7-dash-ism@local");
        ism.setRole(Role.INFORMATION_SECURITY_MANAGER);
        userRepository.save(ism);
        User leader = new User("c7-dash-leader", "c7-dash-leader", "c7-dash-leader@local");
        leader.setRole(Role.ORGANISATION_TEAM_LEADER);
        userRepository.save(leader);

        SecurityCatalog a = new SecurityCatalog();
        a.setName("Dash Catalog A");
        a = catalogRepository.save(a);
        catalogAId = a.getId();
        SecurityCatalog b = new SecurityCatalog();
        b.setName("Dash Catalog B");
        catalogBId = catalogRepository.save(b).getId();

        // months ago: 0, 3, 3, 11 (oldest month of the window), 12 and 14-19 (outside the window); 1 without a catalog
        assessment("Dash 0", a, 0, AssessmentStatus.OPEN);
        assessment("Dash 1 no catalog", null, 1, AssessmentStatus.REVIEW);
        assessment("Dash 3 closed", a, 3, AssessmentStatus.CLOSED);
        assessment("Dash 3 open", a, 3, AssessmentStatus.OPEN);
        assessment("Dash 11", a, 11, AssessmentStatus.OPEN);
        assessment("Dash 12", a, 12, AssessmentStatus.OPEN);
        for (int months = 14; months <= 19; months++) {
            assessment("Dash " + months, a, months, AssessmentStatus.OPEN);
        }

        SecurityControl control = controlRepository.save(new SecurityControl("Dash Control", "d", "D-1"));
        MaturityAnswer answer = new MaturityAnswer("Dash Answer", "d");
        answer.setRating(40);
        answer = maturityAnswerRepository.save(answer);
        answerRepository.save(new AssessmentControlAnswer(control, answer));
        answerRepository.save(new AssessmentControlAnswer(control, answer, "second"));
        AssessmentControlAnswer notApplicable = new AssessmentControlAnswer(control, answer);
        notApplicable.setIsNotApplicable(true);
        answerRepository.save(notApplicable);
        answerRepository.save(new AssessmentControlAnswer(control, null));
    }

    private JsonNode dashboard() throws Exception {
        String body = mockMvc.perform(get("/api/dashboard").with(user("c7-dash-admin").roles("ADMIN"))
                        .accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        return JSON.readTree(body);
    }

    @Test
    void responseHasTheCurrentTopLevelFieldsPlusTheCatalogKpiBlock() throws Exception {
        JsonNode dashboard = dashboard();
        List<String> names = new ArrayList<>();
        dashboard.fieldNames().forEachRemaining(names::add);
        assertThat(names).containsExactlyInAnyOrder("assessmentsCount", "maturityAnswers", "distribution",
                "recentAssessments", "monthlyCreatedAssessments", "catalogKpis");
    }

    @Test
    void countsAllAssessmentsAndOnlyAnsweredApplicableMaturityAnswers() throws Exception {
        JsonNode dashboard = dashboard();
        assertThat(dashboard.get("assessmentsCount").asLong()).isEqualTo(12);
        assertThat(dashboard.get("maturityAnswers").asLong()).isEqualTo(2);
    }

    @Test
    void distributionListsEveryCatalogWithItsAssessmentCount() throws Exception {
        JsonNode distribution = dashboard().get("distribution");
        assertThat(distribution).hasSize(2);
        assertThat(distribution.get(0).get("catalogId").asLong()).isEqualTo(catalogAId);
        assertThat(distribution.get(0).get("catalogName").asText()).isEqualTo("Dash Catalog A");
        assertThat(distribution.get(0).get("count").asLong()).isEqualTo(11);
        assertThat(distribution.get(1).get("catalogId").asLong()).isEqualTo(catalogBId);
        assertThat(distribution.get(1).get("count").asLong()).isZero();
    }

    @Test
    void recentAssessmentsAreTheTenNewestByCreationDate() throws Exception {
        JsonNode recent = dashboard().get("recentAssessments");
        assertThat(recent).hasSize(10);
        List<String> names = new ArrayList<>();
        List<String> dates = new ArrayList<>();
        recent.forEach(n -> {
            names.add(n.get("name").asText());
            dates.add(n.get("creationDate").asText());
        });
        assertThat(names).containsExactlyInAnyOrder("Dash 0", "Dash 1 no catalog", "Dash 3 closed", "Dash 3 open",
                "Dash 11", "Dash 12", "Dash 14", "Dash 15", "Dash 16", "Dash 17");
        assertThat(dates).isSortedAccordingTo(java.util.Comparator.reverseOrder());
    }

    @Test
    void recentAssessmentEntriesCarryIsoDateCatalogNameAndStatus() throws Exception {
        JsonNode recent = dashboard().get("recentAssessments");
        JsonNode first = recent.get(0);
        assertThat(first.get("id").asLong()).isPositive();
        assertThat(first.get("name").asText()).isEqualTo("Dash 0");
        assertThat(first.get("creationDate").asText()).isEqualTo(today.toString());
        assertThat(first.get("catalogName").asText()).isEqualTo("Dash Catalog A");
        assertThat(first.get("status").asText()).isEqualTo("OPEN");
        JsonNode noCatalog = recent.get(1);
        assertThat(noCatalog.get("catalogName").isNull()).isTrue();
        assertThat(noCatalog.get("status").asText()).isEqualTo("REVIEW");
        assertThat(noCatalog.get("creationDate").asText()).isEqualTo(today.minusMonths(1).toString());
    }

    @Test
    void monthlyCreatedCoversTheLast12MonthsOldestFirstWithTheCurrentMonthLast() throws Exception {
        JsonNode monthly = dashboard().get("monthlyCreatedAssessments");
        assertThat(monthly).hasSize(12);
        long[] expected = new long[12];
        expected[11] = 1;
        expected[10] = 1;
        expected[8] = 2;
        expected[0] = 1;
        for (int i = 0; i < 12; i++) {
            assertThat(monthly.get(i).get("count").asLong()).as("month index %d", i).isEqualTo(expected[i]);
            YearMonth ym = YearMonth.now().minusMonths(11 - i);
            assertThat(monthly.get(i).get("label").asText()).endsWith(" " + ym.getYear());
        }
    }

    @Test
    void onlyRolesThatMayOpenTheStatisticsPageCanReadTheApi() throws Exception {
        // CR-007 C7-50 (documented change): the API used to answer every authenticated user; it now follows
        // canAccessStatistics() (ADMIN, ISM) like the /statistics page, because it reports on all assessments.
        mockMvc.perform(get("/api/dashboard").with(user("c7-dash-assessor").roles("ASSESSOR"))
                        .accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/dashboard").with(user("c7-dash-leader").roles("ORGANISATION_TEAM_LEADER"))
                        .accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/dashboard").with(user("c7-dash-ism").roles("INFORMATION_SECURITY_MANAGER"))
                        .accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isOk());
    }

    @Test
    void anonymousCallersAreNotServed() throws Exception {
        int status = mockMvc.perform(get("/api/dashboard").accept(MediaType.APPLICATION_JSON))
                .andReturn().getResponse().getStatus();
        assertThat(status).isIn(302, 401, 403);
    }
}
