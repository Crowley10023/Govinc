package com.govinc.macro.step;

import com.govinc.assessment.Assessment;
import com.govinc.assessment.AssessmentDirectUrlService;
import com.govinc.assessment.AssessmentRepository;
import com.govinc.authorization.AuthorizationService;
import com.govinc.macro.model.MacroStepType;
import com.govinc.service.GeneralConfigService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.support.ServletUriComponentsBuilder;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * {@code CREATE_DIRECT_URL}: creates the direct link of the assessment made by the latest {@code CREATE_ASSESSMENT}
 * step. Same right as "Create URL" on the assessment details (ADMIN/ISM, assessment open); creation goes through
 * {@link AssessmentDirectUrlService}, the service of that endpoint.
 */
@Component
public class CreateDirectUrlStepHandler extends AbstractMacroStepHandler {

    static final String EXPIRY_DAYS = "expiryDays";
    static final int MIN_EXPIRY_DAYS = 1;
    static final int MAX_EXPIRY_DAYS = 365;

    private static final List<MacroFieldDef> FIELDS = List.of(MacroFieldDef.integer(EXPIRY_DAYS));

    @Autowired
    private AuthorizationService authorization;
    @Autowired
    private AssessmentDirectUrlService directUrlService;
    @Autowired
    private AssessmentRepository assessments;
    @Autowired
    private GeneralConfigService generalConfig;

    @Override
    public MacroStepType type() {
        return MacroStepType.CREATE_DIRECT_URL;
    }

    @Override
    public List<MacroFieldDef> fields() {
        return FIELDS;
    }

    @Override
    public boolean isPermitted() {
        return authorization.canAccessAssessmentUrls();
    }

    @Override
    public List<MacroStepType> requires() {
        return List.of(MacroStepType.CREATE_ASSESSMENT);
    }

    @Override
    protected void checkPresetValue(MacroFieldDef def, Object value, MacroIssues issues) {
        checkRange(value, issues);
    }

    @Override
    protected void finish(Map<String, Object> values, RunContext context, MacroIssues issues) {
        Object days = values.get(EXPIRY_DAYS);
        if (days != null) {
            checkRange(days, issues);
        }
    }

    private void checkRange(Object value, MacroIssues issues) {
        int days = (Integer) value;
        if (days < MIN_EXPIRY_DAYS || days > MAX_EXPIRY_DAYS) {
            issues.add("macro.validation.expiryRange", EXPIRY_DAYS, fieldLabel(EXPIRY_DAYS),
                    String.valueOf(MIN_EXPIRY_DAYS), String.valueOf(MAX_EXPIRY_DAYS));
        }
    }

    @Override
    public StepResult execute(ResolvedStep step, RunContext context) {
        requirePermitted();
        Long assessmentId = context.lastAssessmentId();
        if (assessmentId == null) {
            throw new IllegalStateException("No assessment was created by an earlier step");
        }
        Assessment assessment = assessments.findById(assessmentId)
                .orElseThrow(() -> new IllegalStateException("The assessment does not exist"));
        if (!assessment.isOpen()) {
            throw new IllegalStateException("The assessment is not open");
        }
        AssessmentDirectUrlService.Created created = directUrlService.create(assessmentId, (Integer) step.values().get(EXPIRY_DAYS));
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("assessmentId", assessmentId);
        data.put("directUrl", "/assessment-direct/" + created.token());
        data.put("externalUrl", generalConfig.buildAssessmentDirectUrl(created.token(), baseUrl()));
        data.put("expirationDate", created.expirationDate() == null ? null : created.expirationDate().toString());
        return new StepResult(step.position(), type(), data);
    }

    private static String baseUrl() {
        try {
            return ServletUriComponentsBuilder.fromCurrentContextPath().build().toUriString();
        } catch (IllegalStateException e) {
            return "";
        }
    }
}
