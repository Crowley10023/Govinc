package com.govinc.assessment;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;

import java.util.List;
import java.util.Optional;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Comparator;
import java.util.Objects;
import java.time.LocalDate;
import java.util.stream.Collectors;

import com.govinc.maturity.MaturityAnswer;
import com.govinc.maturity.MaturityAnswerRepository;
import com.govinc.service.GeneralConfigService;
import com.govinc.assessment.Assessment;
import com.govinc.catalog.SecurityCatalog;
import com.govinc.catalog.SecurityControl;
import com.govinc.catalog.SecurityControlDomain;
import com.govinc.maturity.MaturityModel;

@Controller
public class AssessmentDirectController {
    @Autowired
    private AssessmentUrlsService assessmentUrlsService;
    @Autowired
    private AssessmentDetailsService detailsService;
    @Autowired
    private MaturityAnswerRepository maturityAnswerRepository; // Added for maturity answers
    @Autowired
    private AssessmentRepository assessmentRepository;
    @Autowired
    private AssessmentDetailsService assessmentDetailsService;
    @Autowired
    private AnsweringGuideService answeringGuideService;

    @Autowired
    private AssessmentPresenceService assessmentPresenceService;

    @Autowired
    private AssessmentSseService assessmentSseService;

    @Autowired
    private GeneralConfigService generalConfigService;

    @Autowired
    private AssessmentStatusTransitionService statusTransitionService;

    @Autowired
    private QualifiedFeedbackService qualifiedFeedbackService;

    @Autowired
    private DirectGuideRateLimiter directGuideRateLimiter;

    @Autowired
    private AssessmentReviewInfo assessmentReviewInfo;
    @Autowired
    private CiaService ciaService;

    @Autowired
    private com.govinc.translation.DirectViewTranslations directViewTranslations;

    @Autowired
    private com.govinc.i18n.Messages msg;

    private String t(String key, String fallback, Object... args) {
        if (msg != null) {
            return msg.getOrDefault(key, fallback, args);
        }
        return args.length == 0 ? fallback : java.text.MessageFormat.format(fallback, args);
    }

    private static final String UNLOCK_SESSION_ATTR_PREFIX = "assessmentDirectUnlocked_";

    // Server-side password gate: a password-protected obfuscated URL is only considered
    // unlocked once validatePassword() has recorded that fact in this HTTP session.
    // (The client-side gate alone is cosmetic; every data/write endpoint must re-check this.)
    private boolean isAssessmentUnlocked(jakarta.servlet.http.HttpSession session, AssessmentUrls urlEntity) {
        String password = urlEntity.getPassword();
        if (password == null || password.trim().isEmpty()) {
            return true;
        }
        return unlockToken(password).equals(session.getAttribute(UNLOCK_SESSION_ATTR_PREFIX + urlEntity.getUrl()));
    }

    // The session remembers a fingerprint of the password it unlocked: when the password is changed or reset,
    // sessions that unlocked the old one are locked again.
    private static String unlockToken(String password) {
        try {
            java.security.MessageDigest digest = java.security.MessageDigest.getInstance("SHA-256");
            return java.util.HexFormat.of().formatHex(digest.digest(password.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private org.springframework.http.ResponseEntity<Map<String, Object>> passwordRequiredResponse() {
        return org.springframework.http.ResponseEntity.status(401).body(Map.of("error", "password_required"));
    }

    // Replaced Thymeleaf mapping with RESTful endpoints

    @GetMapping({"/assessment-direct", "/assessment-direct/"})
    public String showAssessmentDirectLanding() {
        return "assessment-direct-landing";
    }

    // New JSON endpoint: Get all assessment data needed for the direct page (formerly Thymeleaf model)
    @GetMapping("/assessment-direct/{obfuscatedId}/alldata")
    @org.springframework.web.bind.annotation.ResponseBody
    public org.springframework.http.ResponseEntity<?> getAssessmentDirectAllData(
            @PathVariable String obfuscatedId,
            jakarta.servlet.http.HttpSession session) {
        Optional<AssessmentUrls> maybeUrl = assessmentUrlsService.findByObfuscated(obfuscatedId);
        if (maybeUrl.isPresent()) {
            AssessmentUrls urlEntity = maybeUrl.get();
            if (!isAssessmentUnlocked(session, urlEntity)) {
                return passwordRequiredResponse();
            }
            Assessment assessment = urlEntity.getAssessment();
            Map<String, Object> out = new HashMap<>();

            Map<String, Object> assessmentMap = new HashMap<>();
            assessmentMap.put("id", assessment.getId());
            assessmentMap.put("creationDate", assessment.getCreationDate());
            assessmentMap.put("closeDate", assessment.getCloseDate());
            assessmentMap.put("status", assessment.getStatus());
            assessmentMap.put("name", assessment.getName());
            assessmentMap.put("orgUnit", assessment.getOrgUnit() != null ? assessment.getOrgUnit().getName() : "-");
            assessmentMap.put("createdBy", assessment.getCreatedBy() != null ? (assessment.getCreatedBy().getName() + " (" + assessment.getCreatedBy().getEmail() + ")") : null);
            out.put("assessment", assessmentMap);
            out.put("guideVisibleInDirect", assessment.isGuideVisibleInDirect());
            out.put("securityCatalogId", assessment.getSecurityCatalog() != null ? assessment.getSecurityCatalog().getId() : null);
            out.put("catalogHeadline", assessment.getSecurityCatalog() != null ? assessment.getSecurityCatalog().getHeadline() : null);
            boolean feedbackEnabled = assessment.getSecurityCatalog() != null && assessment.getSecurityCatalog().isQualifiedFeedbackEnabled();
            out.put("qualifiedFeedbackEnabled", feedbackEnabled);
            if (feedbackEnabled) out.put("qualifiedFeedback", qualifiedFeedbackService.ratings(assessment.getId()));

            // Controls, sorted (uses frozen snapshot for closed assessments)
            List<SecurityControl> controls = new ArrayList<>(assessment.getEffectiveControls());
            controls.sort(Comparator.comparing(SecurityControl::getName, Comparator.nullsLast(String::compareTo)));
            List<Map<String, Object>> controlsList = controls.stream().map(ctrl -> {
                Map<String, Object> m = new HashMap<>();
                m.put("id", ctrl.getId());
                m.put("name", ctrl.getName());
                m.put("detail", ctrl.getDetail());
                m.put("domainId", ctrl.getSecurityControlDomain() != null ? ctrl.getSecurityControlDomain().getId() : null);
                return m;
            }).collect(Collectors.toList());
            out.put("controls", controlsList);

            // Control Domains, sorted
            List<SecurityControlDomain> securityControlDomains = controls.stream()
                .map(SecurityControl::getSecurityControlDomain)
                .filter(Objects::nonNull)
                .distinct()
                .sorted(Comparator.comparing(SecurityControlDomain::getName, Comparator.nullsLast(String::compareTo)))
                .collect(Collectors.toList());
            List<Map<String, Object>> domainsList = securityControlDomains.stream().map(domain -> {
                Map<String, Object> dm = new HashMap<>();
                dm.put("id", domain.getId());
                dm.put("name", domain.getName());
                dm.put("description", domain.getDescription());
                return dm;
            }).collect(Collectors.toList());
            out.put("securityControlDomains", domainsList);

            // Pass sorted maturity answers from the associated maturity model only
            List<MaturityAnswer> maturityAnswers = new ArrayList<>();
            if (assessment.getSecurityCatalog() != null && assessment.getSecurityCatalog().getMaturityModel() != null) {
                maturityAnswers.addAll(assessment.getSecurityCatalog().getMaturityModel().getMaturityAnswers());
                maturityAnswers.sort(Comparator.comparing(MaturityAnswer::getAnswer, Comparator.nullsLast(String::compareTo)));
            }
            List<Map<String, Object>> maturityList = maturityAnswers.stream().map(ans -> {
                Map<String, Object> am = new HashMap<>();
                am.put("id", ans.getId());
                am.put("answer", ans.getAnswer());
                am.put("rating", ans.getRating());
                am.put("description", ans.getDescription());
                return am;
            }).collect(Collectors.toList());
            out.put("maturityAnswers", maturityList);

            // Control Answers (ctrlId -> answer text if answered)
            Optional<AssessmentDetails> detailsOpt = detailsService.findByAssessmentId(assessment.getId());
            AssessmentDetails details = detailsOpt.orElse(null);
            Map<Long, String> controlAnswers = new HashMap<>();
            Map<Long, String> controlComments = new HashMap<>();
            Map<Long, Boolean> controlNotApplicable = new HashMap<>();
            if (details != null && details.getControlAnswers() != null) {
                for (AssessmentControlAnswer aca : details.getControlAnswers()) {
                    if (aca.getSecurityControl() != null) {
                        if (Boolean.TRUE.equals(aca.getIsNotApplicable())) {
                            controlNotApplicable.put(aca.getSecurityControl().getId(), true);
                            continue;
                        }
                        if (aca.getMaturityAnswer() != null)
                            controlAnswers.put(aca.getSecurityControl().getId(), aca.getMaturityAnswer().getAnswer());
                        if (aca.getComment() != null)
                            controlComments.put(aca.getSecurityControl().getId(), aca.getComment());
                    }
                }
            }
            out.put("controlAnswers", controlAnswers);
            out.put("controlComments", controlComments);
            out.put("notApplicable", controlNotApplicable);

            // answerSummary filtered to maturity answers of this assessment's catalog model
            Set<Long> catalogMaturityAnswerIds = maturityAnswers.stream()
                .map(MaturityAnswer::getId)
                .filter(Objects::nonNull)
                .collect(Collectors.toSet());
            Object summary = detailsService.computeAnswerSummary(details, catalogMaturityAnswerIds);
            out.put("answerSummary", summary);

            // Assessment is open only if status is OPEN
            out.put("isOpen", AssessmentStatus.OPEN.equals(assessment.getStatus()));

            // CR-008 point 6: the note of the last return for rework, until the assessment is submitted again
            assessmentReviewInfo.activeReturn(assessment).ifPresent(returned -> {
                Map<String, Object> returnNote = new HashMap<>();
                returnNote.put("note", returned.getNote());
                returnNote.put("by", returned.getActorName());
                returnNote.put("at", returned.getChangedAt().toString());
                out.put("returnNote", returnNote);
            });
            // CR-008 point 3: the protection needs, read-only, only for catalogs with CIA enabled
            if (CiaService.isEnabled(assessment)) {
                out.put("cia", ciaService.view(assessment, false, false));
            }

            // CR-008 point 5: the texts in the content language of the request (the language switcher / browser language),
            // next to the originals; the original texts above are unchanged because answers are exchanged by their stored text
            out.putAll(directViewTranslations.payload(assessment.getSecurityCatalog(), controls, securityControlDomains, maturityAnswers));

            return org.springframework.http.ResponseEntity.ok(out);
        } else {
            return org.springframework.http.ResponseEntity.status(404).body(Map.of("error", "Not found"));
        }
    }

    // Deleted (replaced) Thymeleaf endpoint, but keep as fallback for old routes:
    @Deprecated
    @GetMapping("/assessment-direct/{obfuscatedId}")
    public String showAssessmentDirect(@PathVariable String obfuscatedId, Model model) {
        if (assessmentUrlsService.findByObfuscated(obfuscatedId).isEmpty()) {
            return "assessment-direct-landing";
        }
        return "assessment-direct"; // fallback, all data fetched via API from now
    }

    // Allow using /assessment-direct.html?id=...
    @GetMapping("/assessment-direct.html")
    public String showAssessmentDirectByParam(@RequestParam("id") String obfuscatedId, Model model) {
        return showAssessmentDirect(obfuscatedId, model);
    }

    // Save/update answer for a single control (AJAX POST from assessment-direct UI)
    @org.springframework.web.bind.annotation.PostMapping("/assessment-direct/{obfuscatedId}/answer")
    @org.springframework.web.bind.annotation.ResponseBody
    public org.springframework.http.ResponseEntity<String> saveDirectAnswer(
            @PathVariable String obfuscatedId,
            @org.springframework.web.bind.annotation.RequestParam Long controlId,
            @org.springframework.web.bind.annotation.RequestParam Long answerId,
            jakarta.servlet.http.HttpSession session) {
        // Resolve the assessment strictly via the obfuscated URL so a caller cannot write to
        // an arbitrary assessment by guessing/incrementing a numeric assessment ID.
        Optional<AssessmentUrls> maybeUrl = assessmentUrlsService.findByObfuscated(obfuscatedId);
        if (!maybeUrl.isPresent()) return org.springframework.http.ResponseEntity.notFound().build();
        AssessmentUrls urlEntity = maybeUrl.get();
        if (!isAssessmentUnlocked(session, urlEntity)) {
            return org.springframework.http.ResponseEntity.status(401).body("password_required");
        }
        Long id = urlEntity.getAssessment().getId();
        // Tamper-safe: only allow writes when assessment is OPEN
        Assessment assessmentCheck = assessmentRepository.findById(id).orElse(null);
        if (assessmentCheck == null) return org.springframework.http.ResponseEntity.notFound().build();
        if (assessmentCheck.getStatus() != AssessmentStatus.OPEN)
            return org.springframework.http.ResponseEntity.status(org.springframework.http.HttpStatus.LOCKED).body("locked");

        Optional<AssessmentDetails> detailsOpt = detailsService.findByAssessmentId(id);
        AssessmentDetails details;
        if (!detailsOpt.isPresent()) {
            details = new AssessmentDetails();
            details.getAssessments().add(assessmentCheck);
            details = detailsService.save(details);
        } else {
            details = detailsOpt.get();
        }
        Set<AssessmentControlAnswer> answers = details.getControlAnswers();
        // Find or add
        AssessmentControlAnswer found = null;
        for (AssessmentControlAnswer aca : answers) {
            if (aca.getSecurityControl() != null && aca.getSecurityControl().getId().equals(controlId)) {
                found = aca;
                break;
            }
        }
        // For direct controller: might not have all beans, basic logic only
        SecurityControl control = null;
        com.govinc.catalog.SecurityControlRepository controlRepo = null;
        try {
            controlRepo = (com.govinc.catalog.SecurityControlRepository)org.springframework.web.context.support.WebApplicationContextUtils
                .getRequiredWebApplicationContext(((org.springframework.web.context.request.ServletRequestAttributes)org.springframework.web.context.request.RequestContextHolder.currentRequestAttributes()).getRequest().getServletContext())
                .getBean(com.govinc.catalog.SecurityControlRepository.class);
            control = controlRepo.findById(controlId).orElse(null);
        } catch (Exception e) { System.out.println("[DEBUG] Exception initializing controlRepo: " + e); }
        MaturityAnswer maturityAnswer = maturityAnswerRepository.findById(answerId).orElse(null);
        if (control == null || maturityAnswer == null) {
            return org.springframework.http.ResponseEntity.badRequest().body("fail");
        }
        if (found == null) {
            found = new AssessmentControlAnswer(control, maturityAnswer);
            answers.add(found);
        } else {
            if (Boolean.TRUE.equals(found.getIsNotApplicable())) {
                return org.springframework.http.ResponseEntity.status(org.springframework.http.HttpStatus.CONFLICT).body("not_applicable");
            }
            found.setMaturityAnswer(maturityAnswer);
            found.setIsNotApplicable(false);
        }
        detailsService.save(details);
        assessmentSseService.broadcast(id, "update", buildDirectUpdatePayload(id));
        return org.springframework.http.ResponseEntity.ok("ok");
    }

    // Save/update comment for a single control (AJAX PUT from direct UI)
    @org.springframework.web.bind.annotation.PutMapping("/assessment-direct/{obfuscatedId}/control/{controlId}/comment")
    @org.springframework.web.bind.annotation.ResponseBody
    public org.springframework.http.ResponseEntity<String> saveDirectComment(
            @PathVariable String obfuscatedId,
            @PathVariable Long controlId,
            @org.springframework.web.bind.annotation.RequestBody Map<String, String> body,
            jakarta.servlet.http.HttpSession session) {
        // Resolve the assessment strictly via the obfuscated URL so a caller cannot write to
        // an arbitrary assessment by guessing/incrementing a numeric assessment ID.
        Optional<AssessmentUrls> maybeUrl = assessmentUrlsService.findByObfuscated(obfuscatedId);
        if (!maybeUrl.isPresent()) return org.springframework.http.ResponseEntity.notFound().build();
        AssessmentUrls urlEntity = maybeUrl.get();
        if (!isAssessmentUnlocked(session, urlEntity)) {
            return org.springframework.http.ResponseEntity.status(401).body("password_required");
        }
        Long id = urlEntity.getAssessment().getId();
        // Tamper-safe: only allow writes when assessment is OPEN
        Assessment assessmentCheck = assessmentRepository.findById(id).orElse(null);
        if (assessmentCheck == null) return org.springframework.http.ResponseEntity.notFound().build();
        if (assessmentCheck.getStatus() != AssessmentStatus.OPEN)
            return org.springframework.http.ResponseEntity.status(org.springframework.http.HttpStatus.LOCKED).body("locked");

        String comment = body.get("comment");
        Optional<AssessmentDetails> detailsOpt = detailsService.findByAssessmentId(id);
        AssessmentDetails details;
        if (!detailsOpt.isPresent()) {
            details = new AssessmentDetails();
            details.getAssessments().add(assessmentCheck);
            details = detailsService.save(details);
        } else {
            details = detailsOpt.get();
        }
        Set<AssessmentControlAnswer> answers = details.getControlAnswers();
        AssessmentControlAnswer found = null;
        for (AssessmentControlAnswer aca : answers) {
            if (aca.getSecurityControl() != null && aca.getSecurityControl().getId().equals(controlId)) {
                found = aca;
                break;
            }
        }
        SecurityControl control = null;
        com.govinc.catalog.SecurityControlRepository controlRepo = null;
        try {
            controlRepo = (com.govinc.catalog.SecurityControlRepository)org.springframework.web.context.support.WebApplicationContextUtils
                .getRequiredWebApplicationContext(((org.springframework.web.context.request.ServletRequestAttributes)org.springframework.web.context.request.RequestContextHolder.currentRequestAttributes()).getRequest().getServletContext())
                .getBean(com.govinc.catalog.SecurityControlRepository.class);
            control = controlRepo.findById(controlId).orElse(null);
        } catch (Exception e) { }
        if (control == null)
            return org.springframework.http.ResponseEntity.badRequest().body("fail");
        if (found == null) {
            // A comment with no answer yet
            found = new AssessmentControlAnswer(control, null, comment);
            answers.add(found);
        } else {
            if (Boolean.TRUE.equals(found.getIsNotApplicable())) {
                return org.springframework.http.ResponseEntity.status(org.springframework.http.HttpStatus.CONFLICT).body("not_applicable");
            }
            found.setComment(comment);
        }
        detailsService.save(details);
        assessmentSseService.broadcast(id, "update", buildDirectUpdatePayload(id));
        return org.springframework.http.ResponseEntity.ok("ok");
    }

    // Web page listing all Assessment URLs
    @GetMapping("/assessment-urls-list")
    public String showAllAssessmentUrls(Model model) {
        System.out.println("show assessment 3 ;-) : " + model);
        List<AssessmentUrls> allUrls = assessmentUrlsService.findAll();
        model.addAttribute("urls", allUrls);
        Map<Long, String> externalUrlById = allUrls.stream()
                .collect(Collectors.toMap(AssessmentUrls::getId,
                        url -> generalConfigService.buildConfiguredExternalAssessmentDirectUrl(url.getUrl())));
        model.addAttribute("externalUrlById", externalUrlById);
        return "assessment-urls-list";
    }

    // Password validation endpoint for assessment-direct
    @PostMapping("/assessment-direct/{obfuscatedId}/validate-password")
    @org.springframework.web.bind.annotation.ResponseBody
    public org.springframework.http.ResponseEntity<?> validatePassword(
            @PathVariable String obfuscatedId,
            @org.springframework.web.bind.annotation.RequestBody Map<String, String> body,
            jakarta.servlet.http.HttpSession session) {
        String providedPassword = body.get("password");
        
        // Check if URL exists
        Optional<AssessmentUrls> maybeUrl = assessmentUrlsService.findByObfuscated(obfuscatedId);
        if (!maybeUrl.isPresent()) {
            return org.springframework.http.ResponseEntity.status(404).body(java.util.Map.of("error", "URL not found"));
        }
        
        // Check if password matches
        boolean isValid = assessmentUrlsService.validatePassword(obfuscatedId, providedPassword);
        if (isValid) {
            // Record the unlock server-side so every other endpoint (alldata/answer/comment/
            // ping/events/finalize) is actually gated, not just the client-side UI.
            String storedPassword = maybeUrl.get().getPassword();
            if (storedPassword != null && !storedPassword.trim().isEmpty()) {
                session.setAttribute(UNLOCK_SESSION_ATTR_PREFIX + obfuscatedId, unlockToken(storedPassword));
            }
            return org.springframework.http.ResponseEntity.ok(java.util.Map.of("success", true));
        } else {
            return org.springframework.http.ResponseEntity.status(401).body(java.util.Map.of("error", t("srv.assessment.direct.invalidPassword", "Invalid password")));
        }
    }

    // Check if password is required for this assessment URL
    @GetMapping("/assessment-direct/{obfuscatedId}/password-required")
    @org.springframework.web.bind.annotation.ResponseBody
    public org.springframework.http.ResponseEntity<?> checkPasswordRequired(@PathVariable String obfuscatedId) {
        Optional<AssessmentUrls> maybeUrl = assessmentUrlsService.findByObfuscated(obfuscatedId);
        if (!maybeUrl.isPresent()) {
            return org.springframework.http.ResponseEntity.status(404).body(java.util.Map.of("error", "URL not found"));
        }
        
        boolean hasPassword = assessmentUrlsService.hasPassword(obfuscatedId);
        return org.springframework.http.ResponseEntity.ok(java.util.Map.of("passwordRequired", hasPassword));
    }

    // Public summary JSON endpoint for assessment-direct
    @GetMapping("/assessment-direct/{obfuscatedId}/data")
    @org.springframework.web.bind.annotation.ResponseBody
    public org.springframework.http.ResponseEntity<?> getAssessmentDirectSummary(
            @PathVariable String obfuscatedId,
            jakarta.servlet.http.HttpSession session) {
        Optional<AssessmentUrls> maybeUrl = assessmentUrlsService.findByObfuscated(obfuscatedId);
        if (maybeUrl.isPresent()) {
            AssessmentUrls urlEntity = maybeUrl.get();
            if (!isAssessmentUnlocked(session, urlEntity)) {
                return passwordRequiredResponse();
            }
            Assessment assessment = urlEntity.getAssessment();
            java.util.Map<String, Object> result = new java.util.HashMap<>();
            result.put("id", assessment.getId());
            result.put("name", assessment.getName());
            result.put("creationDate", assessment.getCreationDate());
            result.put("closeDate", assessment.getCloseDate());
            result.put("status", assessment.getStatus());
            if (assessment.getOrgUnit() != null) {
                result.put("orgUnit", assessment.getOrgUnit().getName());
            } else {
                result.put("orgUnit", "-");
            }
            result.put("createdBy", assessment.getCreatedBy() != null ? assessment.getCreatedBy().getName() + " (" + assessment.getCreatedBy().getEmail() + ")" : null);
            return org.springframework.http.ResponseEntity.ok(result);
        } else {
            return org.springframework.http.ResponseEntity.status(404).body(java.util.Map.of("error", "Not found"));
        }
    }

    private static org.springframework.http.ResponseEntity<Map<String, Object>> guideError(int status, String message) {
        return org.springframework.http.ResponseEntity.status(status).body(Map.of("success", false, "message", message));
    }

    // Every public AI guide call must carry the direct-link token and pass the same gates as the other
    // direct endpoints (valid, not expired, password unlocked) plus guide visibility, OPEN status and a rate limit.
    private org.springframework.http.ResponseEntity<Map<String, Object>> checkGuideAccess(
            String obfuscatedId, jakarta.servlet.http.HttpSession session, jakarta.servlet.http.HttpServletRequest httpRequest) {
        Optional<AssessmentUrls> maybeUrl = assessmentUrlsService.findByObfuscated(obfuscatedId);
        if (maybeUrl.isEmpty() || maybeUrl.get().getAssessment() == null) {
            return guideError(404, t("srv.assessment.direct.linkInvalid", "This link is invalid or has expired."));
        }
        AssessmentUrls urlEntity = maybeUrl.get();
        Assessment assessment = urlEntity.getAssessment();
        LocalDate expiry = assessment.getUrlExpirationDate();
        if (expiry != null && !LocalDate.now().isBefore(expiry)) {
            return guideError(410, t("srv.assessment.direct.linkInvalid", "This link is invalid or has expired."));
        }
        if (!isAssessmentUnlocked(session, urlEntity)) {
            return guideError(401, t("srv.assessment.direct.passwordRequired", "Please enter the password for this link first."));
        }
        if (!assessment.isGuideVisibleInDirect()) {
            return guideError(403, t("srv.assessment.direct.guideUnavailable", "The AI guide is not available for this assessment."));
        }
        if (assessment.getStatus() != AssessmentStatus.OPEN) {
            return guideError(423, t("srv.assessment.direct.notOpen", "Assessment is not open (current status: {0})", String.valueOf(assessment.getStatus())));
        }
        if (!directGuideRateLimiter.tryAcquire(obfuscatedId + "|" + httpRequest.getRemoteAddr())) {
            return guideError(429, t("srv.ai.rateLimited", "Too many AI requests. Please wait a few minutes and try again."));
        }
        return null;
    }

    // Public AI Guide: generate guide questions (direct-link token required)
    @PostMapping("/assessment-direct/{obfuscatedId}/guide/questions")
    @org.springframework.web.bind.annotation.ResponseBody
    public org.springframework.http.ResponseEntity<Map<String, Object>> generateDirectGuideQuestions(
            @PathVariable String obfuscatedId,
            @org.springframework.web.bind.annotation.RequestBody Map<String, Object> request,
            jakarta.servlet.http.HttpSession session,
            jakarta.servlet.http.HttpServletRequest httpRequest) {
        org.springframework.http.ResponseEntity<Map<String, Object>> denied = checkGuideAccess(obfuscatedId, session, httpRequest);
        if (denied != null) return denied;
        Object controlIdObj = request.get("controlId");
        Long controlId = controlIdObj instanceof Number
                ? ((Number) controlIdObj).longValue()
                : controlIdObj != null ? Long.parseLong(controlIdObj.toString()) : null;
        String controlName = (String) request.get("controlName");
        String controlDetail = (String) request.get("controlDetail");
        if (controlId == null || controlName == null || controlName.isBlank()) {
            return guideError(400, "controlId and controlName are required");
        }
        return org.springframework.http.ResponseEntity.ok(answeringGuideService.getAnsweringGuide(controlId, controlName, controlDetail));
    }

    // Public AI Guide: propose maturity answer from guide answers (direct-link token required)
    @PostMapping("/assessment-direct/{obfuscatedId}/guide/answer")
    @org.springframework.web.bind.annotation.ResponseBody
    @SuppressWarnings("unchecked")
    public org.springframework.http.ResponseEntity<Map<String, Object>> proposeDirectGuideAnswer(
            @PathVariable String obfuscatedId,
            @org.springframework.web.bind.annotation.RequestBody Map<String, Object> request,
            jakarta.servlet.http.HttpSession session,
            jakarta.servlet.http.HttpServletRequest httpRequest) {
        org.springframework.http.ResponseEntity<Map<String, Object>> denied = checkGuideAccess(obfuscatedId, session, httpRequest);
        if (denied != null) return denied;
        Object controlIdObj = request.get("controlId");
        Long controlId = controlIdObj instanceof Number
                ? ((Number) controlIdObj).longValue()
                : controlIdObj != null ? Long.parseLong(controlIdObj.toString()) : null;
        Object catalogIdObj = request.get("securityCatalogId");
        Long securityCatalogId = catalogIdObj instanceof Number
                ? ((Number) catalogIdObj).longValue()
                : catalogIdObj != null ? Long.parseLong(catalogIdObj.toString()) : null;
        List<String> questions = (List<String>) request.get("questions");
        List<String> answers = (List<String>) request.get("answers");
        List<Map<String, Object>> maturityModelAnswers = (List<Map<String, Object>>) request.get("maturityModelAnswers");
        if (controlId == null) {
            return guideError(400, "controlId is required");
        }
        return org.springframework.http.ResponseEntity.ok(
                answeringGuideService.proposeAnswerFromGuide(controlId, securityCatalogId, questions, answers, maturityModelAnswers));
    }

    // Public AI Guide: generate answer summary comment (direct-link token required)
    @PostMapping("/assessment-direct/{obfuscatedId}/guide/summary")
    @org.springframework.web.bind.annotation.ResponseBody
    @SuppressWarnings("unchecked")
    public org.springframework.http.ResponseEntity<Map<String, Object>> generateDirectGuideSummary(
            @PathVariable String obfuscatedId,
            @org.springframework.web.bind.annotation.RequestBody Map<String, Object> request,
            jakarta.servlet.http.HttpSession session,
            jakarta.servlet.http.HttpServletRequest httpRequest) {
        org.springframework.http.ResponseEntity<Map<String, Object>> denied = checkGuideAccess(obfuscatedId, session, httpRequest);
        if (denied != null) return denied;
        String controlName = (String) request.get("controlName");
        List<String> questions = (List<String>) request.get("questions");
        List<String> answers = (List<String>) request.get("answers");
        String proposedAnswer = (String) request.get("proposedAnswer");
        if (controlName == null || controlName.isBlank()) {
            return guideError(400, "controlName is required");
        }
        return org.springframework.http.ResponseEntity.ok(
                answeringGuideService.generateAnswerSummary(controlName, questions, answers, proposedAnswer));
    }

    // ---- SSE live-update subscription (public, with anonymous presence) ----

    @GetMapping(value = "/assessment-direct/{obfuscatedId}/events",
            produces = org.springframework.http.MediaType.TEXT_EVENT_STREAM_VALUE)
    @org.springframework.web.bind.annotation.ResponseBody
    public org.springframework.web.servlet.mvc.method.annotation.SseEmitter subscribeDirectEvents(
            @PathVariable String obfuscatedId,
            jakarta.servlet.http.HttpSession session) {
        // Resolve inside a transaction: SSE requests run without an open EntityManager, and a
        // pinned connection on a long-lived stream would starve the pool.
        Long resolvedId = readOnlyTx().execute(s -> {
            Optional<AssessmentUrls> maybeUrl = assessmentUrlsService.findByObfuscated(obfuscatedId);
            if (!maybeUrl.isPresent() || !isAssessmentUnlocked(session, maybeUrl.get())) {
                return null;
            }
            return maybeUrl.get().getAssessment().getId();
        });
        if (resolvedId == null) {
            org.springframework.web.servlet.mvc.method.annotation.SseEmitter dead =
                    new org.springframework.web.servlet.mvc.method.annotation.SseEmitter();
            dead.complete();
            return dead;
        }
        Long assessmentId = resolvedId;
        // Use a per-connection UUID so multiple tabs in the same browser each get a distinct presence entry
        String connectionKey = java.util.UUID.randomUUID().toString();

        // Register anonymous presence
        assessmentPresenceService.register(assessmentId, connectionKey, "Anonymous");

        org.springframework.web.servlet.mvc.method.annotation.SseEmitter emitter =
                assessmentSseService.subscribe(assessmentId, () -> {
                    assessmentPresenceService.remove(assessmentId, connectionKey);
                    assessmentSseService.broadcast(assessmentId, "presence",
                            assessmentPresenceService.getAllUsers(assessmentId));
                });

        try {
            emitter.send(org.springframework.web.servlet.mvc.method.annotation.SseEmitter.event()
                    .name("update")
                    .data(buildDirectUpdatePayload(assessmentId),
                            org.springframework.http.MediaType.APPLICATION_JSON));
        } catch (Exception ex) {
            try { emitter.complete(); } catch (Exception ignored) {}
        }

        // Broadcast updated presence to all subscribers (including assessment-details viewers)
        assessmentSseService.broadcast(assessmentId, "presence",
                assessmentPresenceService.getAllUsers(assessmentId));

        return emitter;
    }

    @Autowired
    private org.springframework.transaction.PlatformTransactionManager transactionManager;

    // Lazy associations are read inside a transaction so the JDBC connection is released on commit.
    private Map<String, Object> buildDirectUpdatePayload(Long assessmentId) {
        return readOnlyTx().execute(status -> buildDirectUpdatePayloadInTx(assessmentId));
    }

    private org.springframework.transaction.support.TransactionTemplate readOnlyTx() {
        org.springframework.transaction.support.TransactionTemplate tx =
                new org.springframework.transaction.support.TransactionTemplate(transactionManager);
        tx.setReadOnly(true);
        return tx;
    }

    private Map<String, Object> buildDirectUpdatePayloadInTx(Long assessmentId) {
        Map<String, Long> controlAnswersMap = new java.util.LinkedHashMap<>();
        Map<String, String> commentsMap = new java.util.LinkedHashMap<>();
        Map<String, Boolean> notApplicableMap = new java.util.LinkedHashMap<>();
        Optional<AssessmentDetails> detailsOpt = detailsService.findByAssessmentId(assessmentId);
        if (detailsOpt.isPresent()) {
            for (AssessmentControlAnswer a : detailsOpt.get().getControlAnswers()) {
                if (a.getSecurityControl() != null && Boolean.TRUE.equals(a.getIsNotApplicable())) {
                    notApplicableMap.put(String.valueOf(a.getSecurityControl().getId()), true);
                    continue;
                }
                if (a.getSecurityControl() != null && a.getMaturityAnswer() != null) {
                    controlAnswersMap.put(String.valueOf(a.getSecurityControl().getId()),
                            a.getMaturityAnswer().getId());
                }
                if (a.getSecurityControl() != null && a.getComment() != null && !a.getComment().isEmpty()) {
                    commentsMap.put(String.valueOf(a.getSecurityControl().getId()), a.getComment());
                }
            }
        }
        Map<String, Object> payload = new java.util.LinkedHashMap<>();
        payload.put("controlAnswers", controlAnswersMap);
        payload.put("comments", commentsMap);
        payload.put("notApplicable", notApplicableMap);
        return payload;
    }

    // Lightweight poll endpoint for assessment-direct (anonymous, read-only)
    @GetMapping("/assessment-direct/{obfuscatedId}/ping")
    @org.springframework.web.bind.annotation.ResponseBody
    public org.springframework.http.ResponseEntity<?> pingAssessmentDirect(
            @PathVariable String obfuscatedId,
            jakarta.servlet.http.HttpSession session) {
        Optional<AssessmentUrls> maybeUrl = assessmentUrlsService.findByObfuscated(obfuscatedId);
        if (!maybeUrl.isPresent()) {
            return org.springframework.http.ResponseEntity.notFound().build();
        }
        if (!isAssessmentUnlocked(session, maybeUrl.get())) {
            return org.springframework.http.ResponseEntity.status(401).body(Map.of("error", "password_required"));
        }
        Assessment assessment = maybeUrl.get().getAssessment();
        // Register presence as "Anonymous" keyed by session ID
        assessmentPresenceService.register(assessment.getId(), session.getId(), "Anonymous");
        Optional<AssessmentDetails> detailsOpt = assessmentDetailsService.findByAssessmentId(assessment.getId());
        long answerCount = 0;
        long maxAnswerId = 0;
        long maturitySum = 0;
        java.util.Map<String, Long> controlAnswersMap = new java.util.LinkedHashMap<>();
        java.util.Map<String, String> commentsMap = new java.util.LinkedHashMap<>();
        java.util.Map<String, Boolean> notApplicableMap = new java.util.LinkedHashMap<>();
        if (detailsOpt.isPresent()) {
            Set<AssessmentControlAnswer> answers = detailsOpt.get().getControlAnswers();
            answerCount = answers.size();
            for (AssessmentControlAnswer a : answers) {
                if (a.getId() != null && a.getId() > maxAnswerId) maxAnswerId = a.getId();
                if (a.getSecurityControl() != null && Boolean.TRUE.equals(a.getIsNotApplicable())) {
                    notApplicableMap.put(String.valueOf(a.getSecurityControl().getId()), true);
                    continue;
                }
                if (a.getMaturityAnswer() != null && a.getMaturityAnswer().getId() != null) {
                    maturitySum += a.getMaturityAnswer().getId();
                }
                if (a.getSecurityControl() != null && a.getMaturityAnswer() != null) {
                    controlAnswersMap.put(String.valueOf(a.getSecurityControl().getId()),
                            a.getMaturityAnswer().getId());
                }
                if (a.getSecurityControl() != null && a.getComment() != null && !a.getComment().isEmpty()) {
                    commentsMap.put(String.valueOf(a.getSecurityControl().getId()), a.getComment());
                }
            }
        }
        String token = answerCount + "|" + maxAnswerId + "|" + maturitySum + "|" + assessment.getStatus();
        java.util.List<String> others = assessmentPresenceService.getOtherUsers(assessment.getId(), session.getId());
        java.util.Map<String, Object> result = new java.util.LinkedHashMap<>();
        result.put("token", token);
        result.put("status", assessment.getStatus().toString());
        result.put("activeUsers", others);
        result.put("controlAnswers", controlAnswersMap);
        result.put("comments", commentsMap);
        result.put("notApplicable", notApplicableMap);
        return org.springframework.http.ResponseEntity.ok(result);
    }

    // Finalize assessment via assessment-direct (POST by obfuscated ID)
    @PostMapping("/assessment-direct/{obfuscatedId}/finalize")
    @org.springframework.web.bind.annotation.ResponseBody
    @org.springframework.transaction.annotation.Transactional
    public org.springframework.http.ResponseEntity<Map<String, Object>> finalizeAssessmentDirect(
            @PathVariable String obfuscatedId,
            jakarta.servlet.http.HttpSession session) {
        Optional<AssessmentUrls> maybeUrl = assessmentUrlsService.findByObfuscated(obfuscatedId);
        if (!maybeUrl.isPresent()) {
            return org.springframework.http.ResponseEntity.notFound().build();
        }
        if (!isAssessmentUnlocked(session, maybeUrl.get())) {
            return org.springframework.http.ResponseEntity.status(401).body(Map.of("success", false, "reason", "password_required"));
        }

        Assessment assessment = assessmentRepository.findByIdForUpdate(maybeUrl.get().getAssessment().getId()).orElse(null);
        if (assessment == null) return org.springframework.http.ResponseEntity.notFound().build();

        // Tamper-safe: only OPEN assessments can be moved to REVIEW
        if (assessment.getStatus() != AssessmentStatus.OPEN) {
            return org.springframework.http.ResponseEntity.status(org.springframework.http.HttpStatus.CONFLICT)
                    .body(Map.of("success", false, "reason", t("srv.assessment.direct.notOpen",
                            "Assessment is not open (current status: {0})", String.valueOf(assessment.getStatus()))));
        }

        // Require at least one answered control before allowing review
        Optional<AssessmentDetails> detailsOpt = assessmentDetailsService.findByAssessmentId(assessment.getId());
        long answeredControls = detailsOpt.map(d -> d.getControlAnswers().stream()
            .filter(a -> !Boolean.TRUE.equals(a.getIsNotApplicable()) && a.getMaturityAnswer() != null).count()).orElse(0L);
        if (answeredControls == 0) {
            return org.springframework.http.ResponseEntity.status(org.springframework.http.HttpStatus.UNPROCESSABLE_ENTITY)
                    .body(Map.of("success", false, "reason", t("srv.assessment.direct.answerOne", "Please answer at least one control before submitting for review.")));
        }

        // Move assessment to REVIEW state so the IS Manager can review before closing
        statusTransitionService.submitFromDirect(assessment);

        return org.springframework.http.ResponseEntity.ok(Map.of("success", true));
    }
}
