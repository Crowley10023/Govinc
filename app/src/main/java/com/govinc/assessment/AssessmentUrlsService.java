package com.govinc.assessment;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.security.SecureRandom;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

@Service
public class AssessmentUrlsService {
    @Autowired
    private AssessmentUrlsRepository urlsRepository;

    @Autowired
    private AssessmentDetailsRepository detailsRepository;

    @Autowired
    private AssessmentRepository assessmentRepository;

    @Autowired
    private com.govinc.i18n.Messages msg;

    private static final int OBFUSCATED_LENGTH = 100;
    private static final String URL_CHARS = "123456789";
    private static final SecureRandom random = new SecureRandom();
    @Autowired
    private com.govinc.service.GeneralConfigService generalConfigService;
    
    // Password generation constants
    private static final String PASSWORD_CHARS = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789!@#$%^&*";
    private static final int DEFAULT_PASSWORD_LENGTH = 16;

    /**
     * Generate new obfuscated url, removing previous for this assessment if present.
     * Returns the new AssessmentUrls entity and links it to the Assessment entity.
     */
    @Transactional
    public AssessmentUrls createOrReplaceUrl(Long assessmentId) {
        return createOrReplaceUrl(assessmentId, null);
    }

    /** As {@link #createOrReplaceUrl(Long)}; {@code lifetimeDays} (null = configured default) sets the expiry. */
    @Transactional
    public AssessmentUrls createOrReplaceUrl(Long assessmentId, Integer lifetimeDays) {
        // Verify assessment exists before the delete
        if (!assessmentRepository.existsById(assessmentId)) {
            throw new IllegalArgumentException(msg.getOrDefault("srv.assessment.notFound", "Assessment not found"));
        }

        // Bulk DELETE — executes immediately, bypassing Hibernate's insert-before-delete
        // flush ordering, and clears the 1st-level cache so the assessment is re-fetched fresh.
        urlsRepository.deleteByAssessmentId(assessmentId);

        // Re-fetch after cache clear (clearAutomatically = true on deleteByAssessmentId)
        Assessment assessment = assessmentRepository.findById(assessmentId)
                .orElseThrow(() -> new IllegalArgumentException(msg.getOrDefault("srv.assessment.notFound", "Assessment not found")));

        // Generate obfuscated string
        String obfuscated = generateObfuscatedUrl();
        AssessmentUrls newUrl = new AssessmentUrls();
        newUrl.setUrl(obfuscated);
        newUrl.setAssessment(assessment);
        assessment.setAssessmentUrls(newUrl);
        // Set the absolute expiration date on the assessment entity
        assessment.setUrlExpirationDate(LocalDate.now().plusDays(
                lifetimeDays != null ? lifetimeDays : generalConfigService.getAssessmentUrlLifetimeDays()));
        // Only save the parent (Assessment); CascadeType.ALL on assessmentUrls will persist the child as well
        assessmentRepository.save(assessment);
        // Do NOT save newUrl directly to prevent duplicate entries
        return newUrl;
    }

    public Optional<AssessmentUrls> findByObfuscated(String obfuscated) {
        return urlsRepository.findByUrl(obfuscated);
    }

    private String generateObfuscatedUrl() {
        StringBuilder sb = new StringBuilder(OBFUSCATED_LENGTH);
        for (int i = 0; i < OBFUSCATED_LENGTH; i++) {
            int idx = random.nextInt(URL_CHARS.length());
            sb.append(URL_CHARS.charAt(idx));
        }
        return sb.toString();
    }

    // --- Required Methods for Controller ---
    public void prolongLifetime(Long id) {
        Optional<AssessmentUrls> optionalUrl = urlsRepository.findById(id);
        if (optionalUrl.isPresent()) {
            AssessmentUrls url = optionalUrl.get();
            Assessment assessment = url.getAssessment();
            if (assessment != null) {
                LocalDate current = assessment.getUrlExpirationDate();
                if (current == null) current = LocalDate.now();
                assessment.setUrlExpirationDate(current.plusDays(5));
                assessmentRepository.save(assessment);
            }
        }
    }

    public void deleteUrl(Long id) {
        Optional<AssessmentUrls> optionalUrl = urlsRepository.findById(id);
        if (optionalUrl.isPresent()) {
            AssessmentUrls url = optionalUrl.get();
            Assessment assessment = url.getAssessment();
            if (assessment != null) {
                assessment.setAssessmentUrls(null);
                assessment.setUrlExpirationDate(null);
                assessmentRepository.save(assessment);
            }
            urlsRepository.deleteById(id);
        }
    }

    public List<AssessmentUrls> findAll() {
        return urlsRepository.findAll();
    }

    /**
     * Removes all assessment URLs whose expiration date has been reached.
     * Called by the scheduled cleanup and by the manual "Check Expiration" button.
     */
    @Transactional
    public int cleanupExpiredUrls() {
        LocalDate today = LocalDate.now();
        List<AssessmentUrls> allUrls = urlsRepository.findAll();
        List<Long> toDelete = new ArrayList<>();
        for (AssessmentUrls url : allUrls) {
            Assessment assessment = url.getAssessment();
            if (assessment != null && assessment.getUrlExpirationDate() != null
                    && !today.isBefore(assessment.getUrlExpirationDate())) {
                toDelete.add(url.getId());
            }
        }
        for (Long urlId : toDelete) {
            deleteUrl(urlId);
        }
        return toDelete.size();
    }

    /**
     * Generate a random password (16 characters by default)
     */
    public String generatePassword() {
        StringBuilder sb = new StringBuilder(DEFAULT_PASSWORD_LENGTH);
        for (int i = 0; i < DEFAULT_PASSWORD_LENGTH; i++) {
            int idx = random.nextInt(PASSWORD_CHARS.length());
            sb.append(PASSWORD_CHARS.charAt(idx));
        }
        return sb.toString();
    }

    /**
     * Set a password for a given assessment URL
     */
    @Transactional
    public void setPassword(Long urlId, String password) {
        Optional<AssessmentUrls> optionalUrl = urlsRepository.findById(urlId);
        if (optionalUrl.isPresent()) {
            AssessmentUrls url = optionalUrl.get();
            url.setPassword(password);
            urlsRepository.save(url);
        }
    }

    /**
     * Validate password for a given assessment URL
     * Returns true if no password is set or if the provided password matches
     */
    public boolean validatePassword(String obfuscatedUrl, String providedPassword) {
        Optional<AssessmentUrls> optionalUrl = urlsRepository.findByUrl(obfuscatedUrl);
        if (!optionalUrl.isPresent()) {
            return false; // URL not found
        }
        AssessmentUrls url = optionalUrl.get();
        String storedPassword = url.getPassword();
        
        // If no password is set, validation passes
        if (storedPassword == null || storedPassword.trim().isEmpty()) {
            return true;
        }
        
        // If password is set, check if provided password matches
        return storedPassword.equals(providedPassword);
    }

    /**
     * Check if a password is set for a given assessment URL
     */
    public boolean hasPassword(String obfuscatedUrl) {
        Optional<AssessmentUrls> optionalUrl = urlsRepository.findByUrl(obfuscatedUrl);
        if (!optionalUrl.isPresent()) {
            return false;
        }
        AssessmentUrls url = optionalUrl.get();
        return url.getPassword() != null && !url.getPassword().trim().isEmpty();
    }

    /**
     * Find an AssessmentUrls by ID
     */
    public AssessmentUrls findById(Long id) {
        return urlsRepository.findById(id).orElse(null);
    }
}
