package com.govinc.assessment;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;

/**
 * The one place that creates the direct (external) link of an assessment (CR-007 D2): used by
 * {@code POST /assessment/{id}/create-url} and by the macro step {@code CREATE_DIRECT_URL}. Authorization is the
 * caller's job. An existing link of the assessment is replaced.
 */
@Service
public class AssessmentDirectUrlService {

    /** The new link: the obfuscated token (path part after {@code /assessment-direct/}) and its expiry date. */
    public record Created(String token, LocalDate expirationDate) { }

    @Autowired
    private AssessmentUrlsService assessmentUrlsService;
    @Autowired
    private AssessmentRepository assessmentRepository;
    @PersistenceContext
    private EntityManager entityManager;

    /** @param lifetimeDays validity in days; null = the configured default lifetime */
    @Transactional
    public Created create(Long assessmentId, Integer lifetimeDays) {
        // the url replacement clears the persistence context; pending changes of this transaction must not be lost
        entityManager.flush();
        AssessmentUrls url = assessmentUrlsService.createOrReplaceUrl(assessmentId, lifetimeDays);
        LocalDate expiry = assessmentRepository.findById(assessmentId).map(Assessment::getUrlExpirationDate).orElse(null);
        return new Created(url.getUrl(), expiry);
    }
}
