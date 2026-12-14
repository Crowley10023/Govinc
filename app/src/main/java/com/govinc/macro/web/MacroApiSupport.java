package com.govinc.macro.web;

import com.govinc.authorization.AuthorizationService;
import com.govinc.macro.service.MacroRequestException;
import com.govinc.macro.service.MacroRequestException.Kind;
import com.govinc.user.User;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/** Role checks of the macro API; the URL security only requires an authenticated user, the rest is decided here. */
@Component
public class MacroApiSupport {

    @Autowired
    private AuthorizationService authorization;

    /** ADMIN or ISM: manage macros (create, edit, delete, validate, list all). */
    public User requireManager() {
        User user = requireUser();
        if (!authorization.canManageMacros()) {
            throw new MacroRequestException(Kind.FORBIDDEN, "macro.error.manageForbidden");
        }
        return user;
    }

    /** Any authenticated user that exists in the application. */
    public User requireUser() {
        User user = authorization.getCurrentUser();
        if (user == null) {
            throw new MacroRequestException(Kind.FORBIDDEN, "macro.error.forbidden");
        }
        return user;
    }

    /** Creating an organizational unit from the create step needs the same right as the organization pages. */
    public boolean canCreateOrgUnit() {
        return authorization.canAccessOrganization();
    }

    public void requireOrgUnitCreation() {
        requireLookupAccess();
        if (!canCreateOrgUnit()) {
            throw new MacroRequestException(Kind.FORBIDDEN, "macro.error.forbidden");
        }
    }

    /** The pickers (lookups) of the editor and of the wizard of a step the user may perform. */
    public void requireLookupAccess() {
        requireUser();
        if (!authorization.canManageMacros() && !authorization.canCreateAssessment()) {
            throw new MacroRequestException(Kind.FORBIDDEN, "macro.error.forbidden");
        }
    }
}
