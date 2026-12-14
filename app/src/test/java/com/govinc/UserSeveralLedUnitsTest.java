package com.govinc;

import com.govinc.assessment.Assessment;
import com.govinc.assessment.AssessmentRepository;
import com.govinc.authorization.AuthorizationService;
import com.govinc.organization.OrgUnit;
import com.govinc.organization.OrgUnitRepository;
import com.govinc.user.Role;
import com.govinc.user.User;
import com.govinc.user.UserRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import java.util.Set;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * CR-007 C7-20 / C7-21: one team leader of several organisation units. The user form edits the lead units, a unit of
 * another leader is taken over, the database allows several units per leader (H2: no unique index on
 * {@code org_unit.leader_id}), and the leadership based access covers every led unit and its children.
 */
@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:cr007_several_units;DB_CLOSE_DELAY=-1;DB_CLOSE_ON_EXIT=false;NON_KEYWORDS=USER,VALUE")
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class UserSeveralLedUnitsTest {

    @Autowired private MockMvc mockMvc;
    @Autowired private UserRepository userRepository;
    @Autowired private OrgUnitRepository orgUnitRepository;
    @Autowired private AssessmentRepository assessmentRepository;
    @Autowired private AuthorizationService authorizationService;
    @Autowired private JdbcTemplate jdbcTemplate;

    @AfterEach
    void clearSecurityContext() {
        SecurityContextHolder.clearContext();
    }

    private User saveUser(String name, Role role) {
        User u = new User(name, name, name + "@local");
        u.setRole(role);
        return userRepository.save(u);
    }

    private OrgUnit unit(String name, User leader, OrgUnit parent) {
        OrgUnit unit = new OrgUnit();
        unit.setName(name);
        unit.setLeader(leader);
        unit.setParent(parent);
        return orgUnitRepository.save(unit);
    }

    private Long assessmentIn(String name, OrgUnit unit) {
        Assessment a = new Assessment();
        a.setName(name);
        a.setOrgUnit(unit);
        return assessmentRepository.save(a).getId();
    }

    private Set<Long> unitsLedBy(Long userId) {
        return orgUnitRepository.findAll().stream()
                .filter(u -> u.getLeader() != null && userId.equals(u.getLeader().getId()))
                .map(OrgUnit::getId).collect(Collectors.toSet());
    }

    @Test
    void noUniqueIndexOnTheLeaderColumn() {
        Integer unique = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM INFORMATION_SCHEMA.INDEXES i "
                        + "JOIN INFORMATION_SCHEMA.INDEX_COLUMNS c ON c.INDEX_SCHEMA = i.INDEX_SCHEMA AND c.INDEX_NAME = i.INDEX_NAME "
                        + "WHERE i.TABLE_NAME = 'ORG_UNIT' AND c.COLUMN_NAME = 'LEADER_ID' "
                        + "AND i.INDEX_TYPE_NAME IN ('UNIQUE INDEX', 'PRIMARY KEY')", Integer.class);
        assertThat(unique).isZero();
    }

    @Test
    void anAdministratorEditsATeamLeaderToLeadThreeUnitsIncludingATakenOverOne() throws Exception {
        User leader = saveUser("c7-three-leader", Role.ORGANISATION_TEAM_LEADER);
        User other = saveUser("c7-three-other", Role.ORGANISATION_TEAM_LEADER);
        saveUser("c7-admin", Role.ADMIN);
        Long keep = unit("Three Keep", leader, null).getId();
        Long drop = unit("Three Drop", leader, null).getId();
        Long free = unit("Three Free", null, null).getId();
        Long taken = unit("Three Taken", other, null).getId();

        mockMvc.perform(post("/users/update/{id}", leader.getId()).with(user("c7-admin").roles("ADMIN")).with(csrf())
                        .param("firstName", "c7-three-leader").param("email", "c7-three-leader@local")
                        .param("role", "ORGANISATION_TEAM_LEADER")
                        .param("leadOrgUnitIds", keep.toString(), free.toString(), taken.toString()))
                .andExpect(status().is3xxRedirection()).andExpect(redirectedUrl("/users"));

        assertThat(unitsLedBy(leader.getId())).containsExactlyInAnyOrder(keep, free, taken);
        assertThat(orgUnitRepository.findById(drop).orElseThrow().getLeader()).isNull();
        assertThat(unitsLedBy(other.getId())).isEmpty();
        assertThat(userRepository.findById(leader.getId()).orElseThrow().getLeadsOrgUnits())
                .extracting(OrgUnit::getId).containsExactlyInAnyOrder(keep, free, taken);
    }

    @Test
    void theUserFormOffersTheLeadUnitsOnEditWithTheirCurrentLeader() throws Exception {
        saveUser("c7-form-admin", Role.ADMIN);
        User leader = saveUser("c7-form-leader", Role.ORGANISATION_TEAM_LEADER);
        User other = saveUser("c7-form-other", Role.ORGANISATION_TEAM_LEADER);
        Long mine = unit("Form Mine", leader, null).getId();
        Long theirs = unit("Form Theirs", other, null).getId();

        String edit = mockMvc.perform(get("/users/edit/{id}", leader.getId()).with(user("c7-form-admin").roles("ADMIN")))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(edit).contains("value=\"ORGANISATION_TEAM_LEADER\"")
                .containsPattern("name=\"leadOrgUnitIds\" value=\"" + mine + "\"[^>]*checked")
                .containsPattern("name=\"leadOrgUnitIds\" value=\"" + theirs + "\"")
                .contains("Form Theirs (led by c7-form-other c7-form-other)")
                .doesNotContain("Form Mine (led by");

        String create = mockMvc.perform(get("/users/new").with(user("c7-form-admin").roles("ADMIN")))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(create).contains("value=\"ORGANISATION_TEAM_LEADER\"").contains("name=\"leadOrgUnitIds\"");
    }

    @Test
    void aTeamLeaderOfSeveralUnitsAccessesTheAssessmentsOfAllUnitsAndTheirChildren() {
        User leader = saveUser("c7-access-leader", Role.ORGANISATION_TEAM_LEADER);
        OrgUnit a = unit("Access A", leader, null);
        OrgUnit b = unit("Access B", leader, null);
        OrgUnit c = unit("Access C", leader, null);
        OrgUnit childOfB = unit("Access B child", null, b);
        OrgUnit foreign = unit("Access Foreign", null, null);
        Long inA = assessmentIn("access-a", a);
        Long inChild = assessmentIn("access-b-child", childOfB);
        Long inC = assessmentIn("access-c", c);
        Long inForeign = assessmentIn("access-foreign", foreign);

        SecurityContextHolder.getContext().setAuthentication(
                new TestingAuthenticationToken("c7-access-leader", "n/a", "ROLE_ORGANISATION_TEAM_LEADER"));

        assertThat(authorizationService.canAccessAssessmentThroughLeadership(inA)).isTrue();
        assertThat(authorizationService.canAccessAssessmentThroughLeadership(inChild)).isTrue();
        assertThat(authorizationService.canAccessAssessmentThroughLeadership(inC)).isTrue();
        assertThat(authorizationService.canAccessAssessmentThroughLeadership(inForeign)).isFalse();
        assertThat(authorizationService.getAccessibleOrgUnits())
                .extracting(OrgUnit::getId).containsExactlyInAnyOrder(a.getId(), b.getId(), c.getId(), childOfB.getId());
    }
}
