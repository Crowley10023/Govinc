package com.govinc.assessment;

import com.govinc.authorization.AuthorizationService;
import com.govinc.i18n.Messages;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * CR-008 point 3: CIA protection needs of an assessment.
 * <ul>
 * <li>{@code GET /assessment/{id}/cia}: who may open the assessment (the data of the block and of the editing dialog).</li>
 * <li>{@code PUT /assessment/{id}/cia} {@code {confidentiality, integrity, availability}}: ADMIN, ISM and the creator;
 * everybody else gets 403. The direct view has no write endpoint at all.</li>
 * </ul>
 */
@RestController
@RequestMapping("/assessment")
public class AssessmentCiaController {

    @Autowired
    private AssessmentRepository assessmentRepository;
    @Autowired
    private CiaService ciaService;
    @Autowired
    private AuthorizationService authorizationService;
    @Autowired
    private Messages msg;

    @GetMapping("/{id}/cia")
    @Transactional(readOnly = true)
    public ResponseEntity<Map<String, Object>> get(@PathVariable Long id) {
        if (!authorizationService.canAccessAssessment(id)) {
            return error(HttpStatus.FORBIDDEN, "srv.assessment.permAccess", "You do not have permission to access this assessment.");
        }
        Assessment assessment = assessmentRepository.findById(id).orElse(null);
        if (assessment == null) {
            return error(HttpStatus.NOT_FOUND, "srv.assessment.return.notFound", "Assessment not found.");
        }
        return ResponseEntity.ok(ciaService.view(assessment, ciaService.canEdit(assessment), true));
    }

    @PutMapping("/{id}/cia")
    public ResponseEntity<Map<String, Object>> update(@PathVariable Long id, @RequestBody Map<String, Object> body) {
        Assessment assessment = assessmentRepository.findById(id).orElse(null);
        if (assessment == null) {
            return error(HttpStatus.NOT_FOUND, "srv.assessment.return.notFound", "Assessment not found.");
        }
        if (!canEditRole(assessment)) {
            return error(HttpStatus.FORBIDDEN, "srv.assessment.cia.permEdit", "You do not have permission to change the protection needs.");
        }
        try {
            Assessment saved = ciaService.update(id, body);
            return ResponseEntity.ok(ciaService.view(saved, true, true));
        } catch (CiaService.CiaException e) {
            return switch (e.problem()) {
                case NOT_FOUND -> error(HttpStatus.NOT_FOUND, "srv.assessment.return.notFound", "Assessment not found.");
                case NOT_ENABLED -> error(HttpStatus.CONFLICT, "srv.assessment.cia.notEnabled", "CIA protection needs are not enabled for the catalog of this assessment.");
                case CLOSED -> error(HttpStatus.CONFLICT, "srv.assessment.cia.closed", "The protection needs of a closed assessment cannot be changed.");
                case INVALID_LEVEL -> error(HttpStatus.BAD_REQUEST, "srv.assessment.cia.invalidLevel", "Unknown protection level.");
            };
        }
    }

    /** ADMIN, ISM and the creator (the catalog switch and the closed state are checked by the service). */
    private boolean canEditRole(Assessment assessment) {
        if (authorizationService.isAdmin() || authorizationService.isInformationSecurityManager()) {
            return true;
        }
        var user = authorizationService.getCurrentUser();
        return user != null && assessment.getCreatedBy() != null && user.getId().equals(assessment.getCreatedBy().getId());
    }

    private ResponseEntity<Map<String, Object>> error(HttpStatus status, String key, String fallback) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("success", false);
        body.put("key", key);
        body.put("message", msg.getOrDefault(key, fallback));
        return ResponseEntity.status(status).body(body);
    }
}
