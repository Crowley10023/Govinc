package com.govinc.assessment;

import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseBody;

import com.govinc.authorization.AuthorizationService;
import com.govinc.organization.OrgUnit;
import com.govinc.organization.OrgUnitService;
import com.govinc.user.Role;
import com.govinc.user.User;

/**
 * Legacy URL space {@code /assessmentdetails}. The old view endpoints (list, details, edit, save, delete) had no template or no
 * caller any more; the working pages are {@code /assessment/list} and {@code /assessment/{id}}. Bookmarks and external links are
 * answered with a 302 to those pages. {@code /assessmentdetails/orgunits} is still used by the org unit picker (org-unit-wizard.js).
 */
@Controller
@RequestMapping("/assessmentdetails")
public class AssessmentDetailsController {
    @Autowired
    private AssessmentDetailsRepository assessmentDetailsRepository;
    @Autowired
    private OrgUnitService orgUnitService;
    @Autowired
    private AuthorizationService authorizationService;
    @Autowired
    private AssessmentRepository assessmentRepository;

    @GetMapping("/list")
    public String list() {
        return "redirect:/assessment/list";
    }

    /** {id} is the primary key of the AssessmentDetails record (not of the assessment): redirect to its first assessment. */
    @GetMapping({"/details/{id}", "/edit/{id}"})
    public String details(@PathVariable Long id) {
        Optional<Assessment> assessment = assessmentDetailsRepository.findById(id)
                .flatMap(details -> details.getAssessments() == null
                        ? Optional.<Assessment>empty()
                        : details.getAssessments().stream().findFirst());
        return assessment.map(a -> "redirect:/assessment/" + a.getId()).orElse("redirect:/assessment/list");
    }

    @GetMapping("/orgunits")
    @ResponseBody
    public List<OrgUnit> getAllOrgUnitsForAssessment() {
        User currentUser = authorizationService.getCurrentUser();
        if (currentUser == null) {
            return java.util.Collections.emptyList();
        }

        Role userRole = currentUser.getRole();

        // ADMIN and ISM can see all org units
        if (userRole == Role.ADMIN || userRole == Role.INFORMATION_SECURITY_MANAGER) {
            return orgUnitService.getAllOrgUnits();
        }

        // ORGANISATION_TEAM_LEADER: return their org units and children
        if (userRole == Role.ORGANISATION_TEAM_LEADER) {
            Set<OrgUnit> accessibleOrgUnits = authorizationService.getAccessibleOrgUnits();
            return new java.util.ArrayList<>(accessibleOrgUnits);
        }

        // ASSESSMENT_DELEGATE and ASSESSOR: return org units from assessments they are assigned to
        if (userRole == Role.ASSESSMENT_DELEGATE || userRole == Role.ASSESSOR) {
            Set<OrgUnit> orgUnitsForDelegate = new HashSet<>();
            List<Assessment> allAssessments = assessmentRepository.findAll();
            for (Assessment assessment : allAssessments) {
                // Check if current user is assigned to this assessment
                if (assessment.getUsers() != null && assessment.getUsers().contains(currentUser)) {
                    if (assessment.getOrgUnit() != null) {
                        orgUnitsForDelegate.add(assessment.getOrgUnit());
                    }
                }
            }
            return new java.util.ArrayList<>(orgUnitsForDelegate);
        }

        // Default: return empty list for unknown roles
        return java.util.Collections.emptyList();
    }
}
