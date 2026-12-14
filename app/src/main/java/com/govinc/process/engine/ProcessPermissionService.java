package com.govinc.process.engine;

import com.govinc.assessment.Assessment;
import com.govinc.assessment.AssessmentStatus;
import com.govinc.user.Role;
import com.govinc.user.User;
import org.springframework.stereotype.Service;

/**
 * CR-006 S3: actions run as a technical process actor but only within the permissions of the process owner (the user
 * who activated the version), re-checked at execution time. The rules mirror what the same user could do in the UI.
 */
@Service
public class ProcessPermissionService {

    /** ADMIN and ISM may design, activate and own processes (same circle as the security framework). */
    public boolean canManage(User user) {
        return user != null && (user.getRole() == Role.ADMIN || user.getRole() == Role.INFORMATION_SECURITY_MANAGER);
    }

    /** Creating tasks, changing task status and sending mails need the governance rights of ADMIN/ISM. */
    public boolean mayRunGeneralAction(User owner) {
        return canManage(owner);
    }

    /**
     * Mirrors the UI: finalize ({@code CLOSED}), reopen ({@code OPEN}) and ready-for-review ({@code OPEN} to
     * {@code REVIEW}) are open to every ADMIN/ISM; any other change needs the creator or an assigned ADMIN/ISM, as
     * {@code /change-status} does.
     */
    public boolean mayChangeAssessmentStatus(User owner, Assessment assessment, AssessmentStatus to) {
        if (!canManage(owner) || assessment == null) {
            return false;
        }
        AssessmentStatus from = assessment.getStatus();
        if (to == AssessmentStatus.CLOSED || to == AssessmentStatus.OPEN
                || (to == AssessmentStatus.REVIEW && from == AssessmentStatus.OPEN)) {
            return true;
        }
        boolean creator = assessment.getCreatedBy() != null && assessment.getCreatedBy().getId() != null
                && assessment.getCreatedBy().getId().equals(owner.getId());
        boolean assigned = assessment.getUsers() != null
                && assessment.getUsers().stream().anyMatch(u -> u.getId() != null && u.getId().equals(owner.getId()));
        return creator || assigned;
    }
}
