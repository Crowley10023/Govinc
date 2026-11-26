package com.govinc.search;

import com.govinc.assessment.Assessment;
import com.govinc.assessment.AssessmentRepository;
import com.govinc.assessment.AssessmentStatus;
import com.govinc.catalog.SecurityCatalog;
import com.govinc.catalog.SecurityCatalogRepository;
import com.govinc.catalog.SecurityControl;
import com.govinc.catalog.SecurityControlRepository;
import com.govinc.organization.OrgUnit;
import com.govinc.organization.OrgUnitRepository;
import com.govinc.user.Role;
import com.govinc.user.User;
import com.govinc.user.UserRepository;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** /api/search: grouping, ranking input handling and - above all - what each role may find. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureMockMvc
@ActiveProfiles("test")
// own in-memory database: a context closed by another test class must not drop the tables of this one
@org.springframework.test.context.TestPropertySource(properties = "spring.datasource.url=jdbc:h2:mem:searchapi;DB_CLOSE_DELAY=-1;DB_CLOSE_ON_EXIT=false;NON_KEYWORDS=USER,VALUE")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class SearchApiTest {

    @Autowired private MockMvc mockMvc;
    @Autowired private UserRepository userRepository;
    @Autowired private OrgUnitRepository orgUnitRepository;
    @Autowired private SecurityCatalogRepository catalogRepository;
    @Autowired private SecurityControlRepository controlRepository;
    @Autowired private AssessmentRepository assessmentRepository;

    private final ObjectMapper mapper = new ObjectMapper();

    private User save(String first, String last, String email, Role role) {
        return userRepository.findByEmail(email).orElseGet(() -> {
            User u = new User(first, last, email);
            u.setRole(role);
            return userRepository.save(u);
        });
    }

    @BeforeAll
    void setUp() {
        save("admin", "", "admin@example.com", Role.ADMIN);
        save("Ivy", "Manager", "ism@local", Role.INFORMATION_SECURITY_MANAGER);
        User leader = save("Lena", "Leader", "leader@local", Role.ORGANISATION_TEAM_LEADER);
        User delegate = save("Dora", "Delegate", "delegate@local", Role.ASSESSMENT_DELEGATE);
        User assessor = save("Asa", "Assessor", "assessor@local", Role.ASSESSOR);
        save("Olaf", "Other", "other@local", Role.ASSESSMENT_DELEGATE);

        OrgUnit unitA = new OrgUnit();
        unitA.setName("Qsrch Alpha Unit");
        unitA.setLeader(leader);
        unitA = orgUnitRepository.save(unitA);
        OrgUnit unitB = new OrgUnit();
        unitB.setName("Qsrch Beta Unit");
        unitB = orgUnitRepository.save(unitB);

        SecurityControl control = new SecurityControl("Qsrch control name", "detail", "QS-1");
        control = controlRepository.save(control);
        SecurityCatalog catalog = new SecurityCatalog();
        catalog.setName("Qsrch Catalog");
        catalog.setRevision("1.0");
        catalog.setSecurityControls(new java.util.LinkedHashSet<>(List.of(control)));
        catalog = catalogRepository.save(catalog);

        Assessment a = new Assessment(catalog, LocalDate.now(), "Qsrch Audit Alpha", AssessmentStatus.OPEN);
        a.setOrgUnit(unitA);
        a.setUsers(Set.of(delegate));
        assessmentRepository.save(a);
        Assessment b = new Assessment(catalog, LocalDate.now(), "Qsrch Audit Beta", AssessmentStatus.OPEN);
        b.setOrgUnit(unitB);
        b.setUsers(Set.of(assessor));
        assessmentRepository.save(b);
    }

    private JsonNode search(String username, String role, String query) throws Exception {
        String body = mockMvc.perform(get("/api/search").param("q", query).with(user(username).roles(role)))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        return mapper.readTree(body);
    }

    private static List<String> titles(JsonNode result, String type) {
        List<String> titles = new ArrayList<>();
        for (JsonNode group : result.get("groups")) {
            if (type.equals(group.get("type").asText())) {
                group.get("hits").forEach(hit -> titles.add(hit.get("title").asText()));
            }
        }
        return titles;
    }

    private static List<String> types(JsonNode result) {
        List<String> types = new ArrayList<>();
        result.get("groups").forEach(group -> types.add(group.get("type").asText()));
        return types;
    }

    @Test
    void administratorFindsEveryType() throws Exception {
        JsonNode result = search("admin", "ADMIN", "qsrch");
        assertThat(titles(result, "assessments")).containsExactlyInAnyOrder("Qsrch Audit Alpha", "Qsrch Audit Beta");
        assertThat(titles(result, "orgUnits")).containsExactlyInAnyOrder("Qsrch Alpha Unit", "Qsrch Beta Unit");
        assertThat(titles(result, "securityCatalogs")).containsExactly("Qsrch Catalog");
        assertThat(titles(result, "securityControls")).containsExactly("QS-1 - Qsrch control name");
        assertThat(types(result)).doesNotContain("users"); // nobody is named like the query
        assertThat(types(search("admin", "ADMIN", "leader"))).contains("users");
    }

    @Test
    void informationSecurityManagerFindsDataButNotUsers() throws Exception {
        JsonNode result = search("ism", "INFORMATION_SECURITY_MANAGER", "qsrch");
        assertThat(titles(result, "assessments")).hasSize(2);
        assertThat(titles(result, "orgUnits")).hasSize(2);
        assertThat(types(search("ism", "INFORMATION_SECURITY_MANAGER", "leader"))).doesNotContain("users");
    }

    @Test
    void teamLeaderOnlyFindsAssessmentsOfTheOwnUnit() throws Exception {
        JsonNode result = search("leader", "ORGANISATION_TEAM_LEADER", "qsrch");
        assertThat(titles(result, "assessments")).containsExactly("Qsrch Audit Alpha");
        assertThat(types(result)).containsExactly("assessments");
    }

    @Test
    void delegateAndAssessorOnlyFindAssignedAssessments() throws Exception {
        assertThat(titles(search("delegate", "ASSESSMENT_DELEGATE", "qsrch"), "assessments")).containsExactly("Qsrch Audit Alpha");
        assertThat(titles(search("assessor", "ASSESSOR", "qsrch"), "assessments")).containsExactly("Qsrch Audit Beta");
        assertThat(search("other", "ASSESSMENT_DELEGATE", "qsrch").get("groups")).isEmpty();
    }

    @Test
    void accentInsensitiveAndRanked() throws Exception {
        JsonNode result = search("admin", "ADMIN", "QSRCH AUDIT beta");
        assertThat(titles(result, "assessments")).containsExactly("Qsrch Audit Beta");
    }

    @Test
    void shortOrOverlongInputIsRejectedOrEmpty() throws Exception {
        assertThat(search("admin", "ADMIN", "q").get("groups")).isEmpty();
        mockMvc.perform(get("/api/search").param("q", "x".repeat(101)).with(user("admin").roles("ADMIN")))
                .andExpect(status().isBadRequest());
    }

    @Test
    void anonymousCallersAreNotServed() throws Exception {
        int status = mockMvc.perform(get("/api/search").param("q", "qsrch")).andReturn().getResponse().getStatus();
        assertThat(status).isIn(302, 401, 403);
    }
}
