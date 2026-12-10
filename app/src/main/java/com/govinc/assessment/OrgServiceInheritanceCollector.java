package com.govinc.assessment;

import com.govinc.i18n.Messages;
import com.govinc.maturity.MaturityAnswer;
import com.govinc.maturity.MaturityModel;
import com.govinc.organization.OrgService;
import com.govinc.organization.OrgServiceAssessment;
import com.govinc.organization.OrgServiceAssessmentControl;
import com.govinc.organization.OrgServiceAssessmentRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** Determines which controls of an assessment inherit their answer from the assessment's org services. */
@Component
class OrgServiceInheritanceCollector {

    @Autowired
    private OrgServiceAssessmentRepository orgServiceAssessmentRepository;

    @Autowired
    private Messages msg;

    Map<Long, OrgServiceInheritance> collect(Assessment assessment) {
        Map<Long, OrgServiceInheritance> inheritanceByControl = new HashMap<>();
        if (assessment == null || assessment.getOrgServices() == null || assessment.getOrgServices().isEmpty()) {
            return inheritanceByControl;
        }
        if (assessment.getSecurityCatalog() == null || assessment.getSecurityCatalog().getMaturityModel() == null) {
            return inheritanceByControl;
        }

        List<Long> orgServiceIds = assessment.getOrgServices().stream()
                .map(OrgService::getId)
                .filter(Objects::nonNull)
                .toList();
        if (orgServiceIds.isEmpty()) {
            return inheritanceByControl;
        }

        List<OrgServiceAssessment> allAssessments = orgServiceAssessmentRepository.findByOrgServiceIdIn(orgServiceIds);
        for (OrgServiceAssessment osa : allAssessments) {
            if (osa.getControls() == null || osa.getControls().isEmpty()) {
                continue;
            }
            String orgServiceName = osa.getOrgService() != null ? osa.getOrgService().getName() : null;
            for (OrgServiceAssessmentControl osac : osa.getControls()) {
                if (!osac.isApplicable() || osac.getPercent() < 0 || osac.getSecurityControl() == null
                        || osac.getSecurityControl().getId() == null) {
                    continue;
                }
                Long ctrlId = osac.getSecurityControl().getId();
                if (inheritanceByControl.containsKey(ctrlId)) {
                    continue;
                }
                MaturityAnswer closest = findClosestMaturityAnswer(
                        assessment.getSecurityCatalog().getMaturityModel(),
                        osac.getPercent());
                if (closest == null) {
                    continue;
                }
                inheritanceByControl.put(ctrlId,
                        new OrgServiceInheritance(closest, osac.getPercent(), orgServiceName, osac.getComment()));
            }
        }
        return inheritanceByControl;
    }

    private MaturityAnswer findClosestMaturityAnswer(MaturityModel maturityModel, int percent) {
        if (maturityModel == null || maturityModel.getMaturityAnswers() == null
                || maturityModel.getMaturityAnswers().isEmpty()) {
            throw new IllegalArgumentException(msg.getOrDefault("srv.assessment.noMaturityAnswers", "No maturity answers provided"));
        }
        List<MaturityAnswer> answers = new ArrayList<>(maturityModel.getMaturityAnswers());
        MaturityAnswer closest = answers.get(0);
        int minDiff = Math.abs(closest.getRating() - percent);
        for (MaturityAnswer ans : answers) {
            int diff = Math.abs(ans.getRating() - percent);
            if (diff < minDiff) {
                minDiff = diff;
                closest = ans;
            }
        }
        return closest;
    }
}
