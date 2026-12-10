package com.govinc;

import com.govinc.organization.OrgUnit;
import com.govinc.organization.OrgUnitRepository;
import com.govinc.user.Role;
import com.govinc.user.User;
import com.govinc.user.UserRepository;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import java.util.Set;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * CR-007 C7-03: characterization of the lead organisation units in {@code POST /users} and
 * {@code POST /users/update/{id}} (H2, units persisted and reloaded). Today an update first releases every unit of an
 * existing team leader and then re-assigns the submitted ones.
 * <p>
 * CR-007 C7-20 changed two pinned behaviours on purpose (point 9, decision D9): creating a team leader together with an
 * unassigned unit used to fail (the unit was saved with a leader that was not persisted yet) and now assigns the unit;
 * a unit that is led by another user used to be silently skipped and is now taken over.
 */
@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:cr007_leadership;DB_CLOSE_DELAY=-1;DB_CLOSE_ON_EXIT=false;NON_KEYWORDS=USER,VALUE")
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class UserLeadershipCharacterizationTest {

    @Autowired private MockMvc mockMvc;
    @Autowired private UserRepository userRepository;
    @Autowired private OrgUnitRepository orgUnitRepository;

    private static RequestPostProcessor admin() { return user("c7-lead-admin").roles("ADMIN"); }

    @BeforeAll
    void setUp() {
        saveUser("c7-lead-admin", Role.ADMIN);
    }

    private User saveUser(String name, Role role) {
        User u = new User(name, name, name + "@local");
        u.setRole(role);
        return userRepository.save(u);
    }

    private Long unit(String name, User leader) {
        OrgUnit unit = new OrgUnit();
        unit.setName(name);
        unit.setLeader(leader);
        return orgUnitRepository.save(unit).getId();
    }

    private Long leaderOf(Long unitId) {
        User leader = orgUnitRepository.findById(unitId).orElseThrow().getLeader();
        return leader == null ? null : leader.getId();
    }

    private Set<Long> unitsLedBy(Long userId) {
        return orgUnitRepository.findAll().stream()
                .filter(u -> u.getLeader() != null && userId.equals(u.getLeader().getId()))
                .map(OrgUnit::getId).collect(Collectors.toSet());
    }

    private MvcResult postCreate(String name, Role role, Long... unitIds) throws Exception {
        var request = post("/users").with(admin()).with(csrf())
                .param("firstName", name).param("email", name + "@example.com").param("role", role.name());
        for (Long id : unitIds) {
            request = request.param("leadOrgUnitIds", id.toString());
        }
        return mockMvc.perform(request).andReturn();
    }

    private Long createUser(String name, Role role, Long... unitIds) throws Exception {
        MvcResult result = postCreate(name, role, unitIds);
        assertThat(result.getResponse().getStatus()).isEqualTo(302);
        assertThat(result.getResponse().getRedirectedUrl()).isEqualTo("/users");
        return userRepository.findByEmail(name + "@example.com").orElseThrow().getId();
    }

    private void update(Long id, String name, Role role, Long... unitIds) throws Exception {
        var request = post("/users/update/{id}", id).with(admin()).with(csrf())
                .param("firstName", name).param("email", name + "@local").param("role", role.name());
        for (Long unitId : unitIds) {
            request = request.param("leadOrgUnitIds", unitId.toString());
        }
        mockMvc.perform(request).andExpect(status().is3xxRedirection()).andExpect(redirectedUrl("/users"));
    }

    @Test
    void creatingATeamLeaderWithAFreeUnitAssignsTheUnit() throws Exception {
        Long free = unit("Create Free", null);

        Long leaderId = createUser("c7-create-free", Role.ORGANISATION_TEAM_LEADER, free);

        assertThat(leaderOf(free)).isEqualTo(leaderId);
        assertThat(userRepository.findById(leaderId).orElseThrow().getLeadsOrgUnits())
                .extracting(OrgUnit::getId).containsExactly(free);
    }

    @Test
    void creatingATeamLeaderTakesOverUnitsOfAnotherLeaderAndIgnoresUnknownIds() throws Exception {
        User existing = saveUser("c7-existing-leader", Role.ORGANISATION_TEAM_LEADER);
        Long taken = unit("Create Taken", existing);
        Long free = unit("Create Free Two", null);

        Long leaderId = createUser("c7-create-takeover", Role.ORGANISATION_TEAM_LEADER, taken, free, 987654L);

        assertThat(leaderOf(taken)).isEqualTo(leaderId);
        assertThat(unitsLedBy(leaderId)).containsExactlyInAnyOrder(taken, free);
        assertThat(unitsLedBy(existing.getId())).isEmpty();
    }

    @Test
    void otherRolesDoNotLeadUnitsEvenWhenUnitsAreSubmitted() throws Exception {
        Long free = unit("Create Not A Leader", null);

        Long userId = createUser("c7-create-assessor", Role.ASSESSOR, free);

        assertThat(leaderOf(free)).isNull();
        assertThat(unitsLedBy(userId)).isEmpty();
    }

    @Test
    void updateReleasesAllCurrentUnitsAndAssignsTheSubmittedOnes() throws Exception {
        User leader = saveUser("c7-update", Role.ORGANISATION_TEAM_LEADER);
        Long a = unit("Update A", leader);
        Long b = unit("Update B", leader);
        Long c = unit("Update C", null);
        assertThat(userRepository.findById(leader.getId()).orElseThrow().getLeadsOrgUnits())
                .extracting(OrgUnit::getId).containsExactlyInAnyOrder(a, b);

        update(leader.getId(), "c7-update", Role.ORGANISATION_TEAM_LEADER, b, c);

        assertThat(leaderOf(a)).isNull();
        assertThat(unitsLedBy(leader.getId())).containsExactlyInAnyOrder(b, c);
        assertThat(userRepository.findById(leader.getId()).orElseThrow().getLeadsOrgUnits())
                .extracting(OrgUnit::getId).containsExactlyInAnyOrder(b, c);
    }

    @Test
    void updateWithoutUnitsAndUpdateToAnotherRoleReleaseEveryUnit() throws Exception {
        User first = saveUser("c7-release-1", Role.ORGANISATION_TEAM_LEADER);
        User second = saveUser("c7-release-2", Role.ORGANISATION_TEAM_LEADER);
        Long a = unit("Release A", first);
        Long b = unit("Release B", second);

        update(first.getId(), "c7-release-1", Role.ORGANISATION_TEAM_LEADER);
        update(second.getId(), "c7-release-2", Role.ASSESSOR, b);

        assertThat(leaderOf(a)).isNull();
        assertThat(leaderOf(b)).isNull();
        assertThat(userRepository.findById(second.getId()).orElseThrow().getRole()).isEqualTo(Role.ASSESSOR);
    }

    @Test
    void aUnitOfAnotherLeaderIsTakenOverOnUpdate() throws Exception {
        User leader = saveUser("c7-update-skip", Role.ORGANISATION_TEAM_LEADER);
        Long mine = unit("Update Mine", leader);
        User other = saveUser("c7-update-other", Role.ORGANISATION_TEAM_LEADER);
        Long theirs = unit("Update Theirs", other);

        update(leader.getId(), "c7-update-skip", Role.ORGANISATION_TEAM_LEADER, mine, theirs);

        assertThat(leaderOf(theirs)).isEqualTo(leader.getId());
        assertThat(unitsLedBy(leader.getId())).containsExactlyInAnyOrder(mine, theirs);
        assertThat(unitsLedBy(other.getId())).isEmpty();
    }

    @Test
    void severalLedUnitsArePersistedAndReloadedTogether() {
        User leader = saveUser("c7-several", Role.ORGANISATION_TEAM_LEADER);
        Long a = unit("Several A", leader);
        Long b = unit("Several B", leader);
        Long c = unit("Several C", leader);

        assertThat(userRepository.findById(leader.getId()).orElseThrow().getLeadsOrgUnits())
                .extracting(OrgUnit::getId).containsExactlyInAnyOrder(a, b, c);
    }

    @Test
    void onlyAdministratorsMayChangeLeadership() throws Exception {
        Long free = unit("Forbidden Unit", null);
        User target = saveUser("c7-forbidden-target", Role.ORGANISATION_TEAM_LEADER);
        saveUser("c7-lead-ism", Role.INFORMATION_SECURITY_MANAGER);
        RequestPostProcessor ism = user("c7-lead-ism").roles("INFORMATION_SECURITY_MANAGER");

        mockMvc.perform(post("/users").with(ism).with(csrf()).param("firstName", "c7-forbidden-new")
                        .param("email", "c7-forbidden-new@example.com").param("role", "ORGANISATION_TEAM_LEADER")
                        .param("leadOrgUnitIds", free.toString()))
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/users/update/{id}", target.getId()).with(ism).with(csrf())
                        .param("firstName", "c7-forbidden-target").param("email", "c7-forbidden-target@local")
                        .param("role", "ORGANISATION_TEAM_LEADER").param("leadOrgUnitIds", free.toString()))
                .andExpect(status().isForbidden());

        assertThat(leaderOf(free)).isNull();
        assertThat(userRepository.findByEmail("c7-forbidden-new@example.com")).isEmpty();
    }
}
