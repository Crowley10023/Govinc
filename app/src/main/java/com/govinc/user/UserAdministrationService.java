package com.govinc.user;

import com.govinc.organization.OrgUnit;
import com.govinc.organization.OrgUnitRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * Saves a user together with the organisation units he leads (CR-007 point 9) in one transaction. An organisation
 * unit has exactly one leader: a selected unit that is led by somebody else is taken over, units of this user that
 * are no longer selected are released, ids that do not exist are ignored.
 */
@Service
public class UserAdministrationService {

    private final UserRepository userRepository;
    private final OrgUnitRepository orgUnitRepository;

    public UserAdministrationService(UserRepository userRepository, OrgUnitRepository orgUnitRepository) {
        this.userRepository = userRepository;
        this.orgUnitRepository = orgUnitRepository;
    }

    @Transactional
    public User create(User user, List<Long> leadOrgUnitIds) {
        User saved = userRepository.save(user);
        if (Role.ORGANISATION_TEAM_LEADER == saved.getRole()) {
            applyLeadership(saved, leadOrgUnitIds);
        }
        return saved;
    }

    /**
     * @param user the submitted form values (id already set)
     */
    @Transactional
    public User update(User user, List<Long> leadOrgUnitIds) {
        Optional<User> existing = userRepository.findById(user.getId());
        boolean wasTeamLeader = existing.isPresent() && Role.ORGANISATION_TEAM_LEADER == existing.get().getRole();
        existing.ifPresent(e -> user.setMailForNewTasks(e.isMailForNewTasks()));
        User saved = userRepository.save(user);
        if (Role.ORGANISATION_TEAM_LEADER == saved.getRole()) {
            applyLeadership(saved, leadOrgUnitIds);
        } else if (wasTeamLeader) {
            applyLeadership(saved, List.of());
        }
        return saved;
    }

    private void applyLeadership(User leader, List<Long> requestedIds) {
        Set<Long> wanted = new LinkedHashSet<>();
        if (requestedIds != null) {
            for (Long id : requestedIds) {
                if (id != null) wanted.add(id);
            }
        }
        for (OrgUnit current : orgUnitRepository.findByLeaderId(leader.getId())) {
            if (!wanted.contains(current.getId())) {
                current.setLeader(null);
                orgUnitRepository.save(current);
                leader.removeLeadsOrgUnit(current);
            }
        }
        for (Long id : wanted) {
            Optional<OrgUnit> found = orgUnitRepository.findById(id);
            if (found.isEmpty()) continue;
            OrgUnit unit = found.get();
            User previous = unit.getLeader();
            if (previous != null && leader.getId().equals(previous.getId())) {
                leader.addLeadsOrgUnit(unit);
                continue;
            }
            if (previous != null) previous.removeLeadsOrgUnit(unit);
            unit.setLeader(leader);
            orgUnitRepository.save(unit);
            leader.addLeadsOrgUnit(unit);
        }
    }
}
