package com.govinc.assessment;

import com.govinc.catalog.SecurityCatalog;
import com.govinc.catalog.SecurityCatalogService;
import com.govinc.catalog.SecurityControl;
import com.govinc.catalog.SecurityControlRepository;
import com.govinc.compliance.ComplianceCheck;
import com.govinc.compliance.ComplianceCheckRepository;
import com.govinc.compliance.ComplianceService;
import com.govinc.compliance.ComplianceThreshold;
import com.govinc.maturity.MaturityAnswer;
import com.govinc.maturity.MaturityAnswerRepository;
import com.govinc.organization.OrgUnit;
import com.govinc.organization.OrgUnitService;
import com.govinc.organization.OrgService;
import com.govinc.organization.OrgServiceService;
import com.govinc.organization.OrgServiceAssessment;
import com.govinc.organization.OrgServiceAssessmentControl;
import com.govinc.user.Role;
import com.govinc.user.User;
import com.govinc.user.UserRepository;
import com.govinc.catalog.SecurityControlDomain;
import com.govinc.entity.OrganisationDetailsRepository;
import com.govinc.util.OpenAIUtil;
import com.govinc.authorization.AuthorizationService;
import com.govinc.authorization.UnauthorizedException;
import com.govinc.governance.GovernanceProjectRepository;

import java.util.stream.StreamSupport;

import org.apache.poi.ss.usermodel.*;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;
import org.springframework.util.MultiValueMap;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.stream.Collectors;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

@Controller
@RequestMapping("/assessment")
public class AssessmentController {
    @Autowired
    private QualifiedFeedbackService qualifiedFeedbackService;
    @Autowired
    private com.govinc.governance.GovernanceTaskRepository governanceTaskRepository;
    @Autowired
    private com.govinc.governance.GovernanceTaskService governanceTaskService;
    private static final DateTimeFormatter FRIENDLY_DATE_FORMATTER = DateTimeFormatter.ofPattern("dd MMM yyyy");

    @Autowired
    private AssessmentRepository assessmentRepository;
    @Autowired
    private SecurityCatalogService securityCatalogService;
    @Autowired
    private AssessmentDetailsService assessmentDetailsService;
    @Autowired
    private SecurityControlRepository securityControlRepository;
    @Autowired
    private MaturityAnswerRepository maturityAnswerRepository;
    @Autowired
    private AssessmentControlAnswerRepository assessmentControlAnswerRepository;

    @Autowired
    private com.govinc.organization.OrgServiceAssessmentRepository orgServiceAssessmentRepository;

    @Autowired
    private AssessmentUrlsService assessmentUrlsService;

    // --- Inject UserRepository ---
    @Autowired
    private UserRepository userRepository;

    // --- Inject OrgUnitService ---
    @Autowired
    private OrgUnitService orgUnitService;

    // --- Inject OrgServiceService ---
    @Autowired
    private OrgServiceService orgServiceService;

    @Autowired
    private AssessmentReporter assessmentReporter;

    @Autowired
    private AssessmentReporterWord assessmentReporterWord;

    @Autowired
    private com.govinc.i18n.Messages reportMsg;

    @Autowired
    private OrganisationDetailsRepository organisationDetailsRepository;

    @Autowired
    private OpenAIUtil openAIUtil;
    
    @Autowired
    private AuthorizationService authorizationService;

    @Autowired
    private com.govinc.i18n.Messages msg;

    private UnauthorizedException denied(String key, String fallback) {
        return new UnauthorizedException(msg.getOrDefault(key, fallback));
    }

    @Autowired
    private ComplianceCheckRepository complianceCheckRepository;

    @Autowired
    private ComplianceService complianceService;

    @Autowired
    private GovernanceProjectRepository governanceProjectRepository;

    @Autowired
    private AssessmentStereotypeRepository assessmentStereotypeRepository;

    @Autowired
    private AssessmentPresenceService assessmentPresenceService;

    @Autowired
    private AssessmentSseService assessmentSseService;

    @GetMapping("/create")
    public String showCreateAssessmentForm(Model model) {
        // Authorization check: only ADMIN and ISM can create assessments
        if (!authorizationService.canCreateAssessment()) {
            throw denied("srv.assessment.permCreate", "You do not have permission to create assessments.");
        }
        List<SecurityCatalog> catalogs = securityCatalogService.findAll();
        model.addAttribute("catalogs", catalogs);
        // --- Add users list to model ---
        List<User> users = userRepository.findAll();
        model.addAttribute("users", users);
        // --- Add org units to model ---
        List<OrgUnit> orgUnits = orgUnitService.getAllOrgUnits();
        model.addAttribute("orgUnits", orgUnits);
        // --- Add org services to model ---
        List<OrgService> orgServices = orgServiceService.getAllOrgServices();
        model.addAttribute("orgServices", orgServices);
        return "create-assessment";
    }

    @GetMapping("/create-campaign")
    public String showCreateCampaignForm(Model model) {
        if (!authorizationService.canCreateAssessment()) {
            throw denied("srv.assessment.permCreate", "You do not have permission to create assessments.");
        }
        model.addAttribute("catalogs", securityCatalogService.findAll());
        model.addAttribute("users", userRepository.findAll());
        model.addAttribute("orgServices", orgServiceService.getAllOrgServices());
        // Pass all org units as a flat list with id, name, parentId for client-side tree building
        List<OrgUnit> allUnits = orgUnitService.getAllOrgUnits();
        List<Map<String, Object>> orgUnitsJson = new ArrayList<>();
        for (OrgUnit ou : allUnits) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", ou.getId());
            m.put("name", ou.getName());
            m.put("parentId", ou.getParent() != null ? ou.getParent().getId() : null);
            orgUnitsJson.add(m);
        }
        model.addAttribute("orgUnitsJson", orgUnitsJson);
        return "create-campaign";
    }

    @PostMapping("/create-campaign")
    public String createCampaign(
            @RequestParam("catalogId") Long catalogId,
            @RequestParam(value = "namePrefix", required = false) String namePrefix,
            @RequestParam(value = "orgUnitIds", required = false) List<Long> orgUnitIds,
            @RequestParam(value = "orgServiceIds", required = false) List<Long> orgServiceIds,
            @RequestParam(value = "userIds", required = false) List<Long> userIds,
            @RequestParam(value = "guideVisibleInDirect", defaultValue = "false") boolean guideVisibleInDirect) {
        if (!authorizationService.canCreateAssessment()) {
            throw denied("srv.assessment.permCreate", "You do not have permission to create assessments.");
        }
        SecurityCatalog catalog = securityCatalogService.findById(catalogId).orElse(null);
        if (catalog == null || orgUnitIds == null || orgUnitIds.isEmpty()) {
            return "redirect:/assessment/list";
        }
        Set<OrgService> orgServices = new HashSet<>();
        if (orgServiceIds != null && !orgServiceIds.isEmpty()) {
            for (Long sid : orgServiceIds) {
                orgServiceService.getOrgService(sid).ifPresent(orgServices::add);
            }
        }
        Set<User> users = new HashSet<>();
        if (userIds != null && !userIds.isEmpty()) {
            for (Long uid : userIds) {
                userRepository.findById(uid).ifPresent(users::add);
            }
        }
        User currentUser = null;
        try { currentUser = authorizationService.getCurrentUser(); } catch (Exception ignored) {}

        String prefix = (namePrefix != null && !namePrefix.trim().isEmpty()) ? namePrefix.trim() : null;

        for (Long ouId : orgUnitIds) {
            OrgUnit orgUnit = orgUnitService.getOrgUnit(ouId).orElse(null);
            if (orgUnit == null) continue;
            Assessment a = new Assessment();
            String aName = prefix != null
                    ? prefix + " - " + orgUnit.getName()
                    : orgUnit.getName().replaceAll("[^a-zA-Z0-9]+", "_") + "_Campaign_" + LocalDate.now();
            a.setName(aName);
            a.setSecurityCatalog(catalog);
            a.setCreationDate(LocalDate.now());
            a.setGuideVisibleInDirect(guideVisibleInDirect);
            a.setCreatedBy(currentUser);
            a.setOrgUnit(orgUnit);
            if (!orgServices.isEmpty()) a.setOrgServices(new HashSet<>(orgServices));
            if (!users.isEmpty()) a.setUsers(new HashSet<>(users));
            assessmentRepository.save(a);
        }
        return "redirect:/assessment/list";
    }

    // AJAX: get predecessor candidates for catalog + orgUnit combination
    @GetMapping("/predecessors")
    @ResponseBody
    public List<Map<String, Object>> getPredecessors(
            @RequestParam Long catalogId,
            @RequestParam Long orgUnitId) {
        if (!authorizationService.canCreateAssessment()) {
            throw denied("srv.common.noPermission", "You do not have permission.");
        }
        List<Assessment> candidates = assessmentRepository.findBySecurityCatalogIdAndOrgUnitId(catalogId, orgUnitId);
        List<Map<String, Object>> result = new ArrayList<>();
        for (Assessment a : candidates) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("id", a.getId());
            item.put("name", a.getName());
            item.put("status", a.getStatus().toString());
            item.put("creationDate", a.getCreationDate() != null ? a.getCreationDate().toString() : "");
            result.add(item);
        }
        return result;
    }

    // AJAX: get compliance checks for a given catalog
    @GetMapping("/compliance-checks")
    @ResponseBody
    public List<Map<String, Object>> getComplianceChecksForCatalog(@RequestParam Long catalogId) {
        if (!authorizationService.canCreateAssessment()) {
            throw denied("srv.common.noPermission", "You do not have permission.");
        }
        List<ComplianceCheck> checks = complianceCheckRepository.findBySecurityCatalogId(catalogId);
        List<Map<String, Object>> result = new ArrayList<>();
        for (ComplianceCheck cc : checks) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("id", cc.getId());
            item.put("name", cc.getName());
            item.put("description", cc.getDescription() != null ? cc.getDescription() : "");
            result.add(item);
        }
        return result;
    }

    // POST handler for create-assessment
    @PostMapping("/create")
    public String createAssessment(
            @RequestParam("catalogId") Long catalogId,
            @RequestParam(value = "name", required = false) String providedName,
            @RequestParam(value = "orgUnitId", required = false) Long orgUnitId,
            @RequestParam(value = "userIds", required = false) List<Long> userIds,
            @RequestParam(value = "orgServiceIds", required = false) List<Long> orgServiceIds,
            @RequestParam(value = "predecessorId", required = false) Long predecessorId,
            @RequestParam(value = "complianceCheckId", required = false) Long complianceCheckId,
            @RequestParam(value = "guideVisibleInDirect", defaultValue = "false") boolean guideVisibleInDirect) {
        if (!authorizationService.canCreateAssessment()) {
            throw denied("srv.assessment.permCreate", "You do not have permission to create assessments.");
        }
        SecurityCatalog catalog = securityCatalogService.findById(catalogId).orElse(null);
        if (catalog == null) {
            return "redirect:/assessment/list";
        }
        Assessment assessment = new Assessment();
        // Use provided name if given, otherwise generate one
        String assessmentName;
        if (providedName != null && !providedName.trim().isEmpty()) {
            assessmentName = providedName.trim();
        } else {
            assessmentName = "Assessment_" + java.time.LocalDate.now();
            if (orgUnitId != null) {
                OrgUnit orgUnit = orgUnitService.getOrgUnit(orgUnitId).orElse(null);
                if (orgUnit != null) {
                    assessmentName = orgUnit.getName().replaceAll("[^a-zA-Z0-9]+", "_") + "_" + java.time.LocalDate.now();
                }
            }
        }
        assessment.setName(assessmentName);
        assessment.setSecurityCatalog(catalog);
        assessment.setCreationDate(LocalDate.now());
        assessment.setGuideVisibleInDirect(guideVisibleInDirect);
        try {
            assessment.setCreatedBy(authorizationService.getCurrentUser());
        } catch (Exception e) {
            // ignore if current user cannot be determined
        }
        if (orgUnitId != null) {
            OrgUnit orgUnit = orgUnitService.getOrgUnit(orgUnitId).orElse(null);
            if (orgUnit != null) {
                assessment.setOrgUnit(orgUnit);
            }
        }
        if (userIds != null && !userIds.isEmpty()) {
            Set<User> users = userIds.stream()
                    .map(id -> userRepository.findById(id).orElse(null))
                    .filter(Objects::nonNull)
                    .collect(Collectors.toSet());
            assessment.setUsers(users);
        }
        if (orgServiceIds != null && !orgServiceIds.isEmpty()) {
            Set<OrgService> orgServices = orgServiceIds.stream()
                    .map(id -> orgServiceService.getOrgService(id).orElse(null))
                    .filter(Objects::nonNull)
                    .collect(Collectors.toSet());
            assessment.setOrgServices(orgServices);
        }
        // Set predecessor
        Assessment predecessor = null;
        if (predecessorId != null) {
            predecessor = assessmentRepository.findById(predecessorId).orElse(null);
            if (predecessor != null) {
                assessment.setPredecessor(predecessor);
            }
        }
        // Set compliance check
        if (complianceCheckId != null) {
            ComplianceCheck cc = complianceCheckRepository.findById(complianceCheckId).orElse(null);
            if (cc != null) {
                assessment.setComplianceCheck(cc);
            }
        }
        assessment = assessmentRepository.save(assessment);

        // Copy answers from predecessor if selected
        if (predecessor != null) {
            Optional<AssessmentDetails> predDetailsOpt = assessmentDetailsService.findByAssessmentId(predecessor.getId());
            if (predDetailsOpt.isPresent()) {
                AssessmentDetails predDetails = predDetailsOpt.get();
                AssessmentDetails newDetails = new AssessmentDetails();
                Set<Assessment> aSet = new HashSet<>();
                aSet.add(assessment);
                newDetails.setAssessments(aSet);
                newDetails.setDate(LocalDate.now());
                Set<AssessmentControlAnswer> copiedAnswers = new HashSet<>();
                for (AssessmentControlAnswer orig : predDetails.getControlAnswers()) {
                    AssessmentControlAnswer copy = new AssessmentControlAnswer(
                            orig.getSecurityControl(),
                            orig.getMaturityAnswer(),
                            orig.getComment());
                    copy.setIsOverride(orig.getIsOverride());
                        copy.setIsNotApplicable(orig.getIsNotApplicable());
                    copy = assessmentControlAnswerRepository.save(copy);
                    copiedAnswers.add(copy);
                }
                newDetails.setControlAnswers(copiedAnswers);
                assessmentDetailsService.save(newDetails);
            }
        }

        return "redirect:/assessment/" + assessment.getId();
    }

    @GetMapping("/list")
    public String showAssessments(Model model) {
        // Authorization check: user must have permission to view assessments
        if (!authorizationService.canViewAssessmentList()) {
            throw denied("srv.assessment.permView", "You do not have permission to view assessments.");
        }
        
        // Get filtered list based on user role
        java.util.List<Assessment> assessments = assessmentRepository.findAll();
        java.util.List<Assessment> filtered = new java.util.ArrayList<>();
        
        for (Assessment assessment : assessments) {
            if (authorizationService.canAccessAssessment(assessment.getId())) {
                if (assessment.getCreationDate() == null) {
                    assessment.setCreationDate(LocalDate.now());
                    assessmentRepository.save(assessment);
                }
                filtered.add(assessment);
            }
        }
        
        model.addAttribute("assessments", filtered);
        // Ensure the template and client-side filtering always use creationDate
        model.addAttribute("isAdminOrISM", authorizationService.isAdmin() || authorizationService.isInformationSecurityManager());
        return "assessment-list";
    }

    // Add this mapping to serve assessment-step-controls.html as per your flow
    @GetMapping("/{id}/controls")
    public String assessmentStepControls(@PathVariable Long id, Model model) {
        if (!authorizationService.canAccessAssessment(id)) {
            throw denied("srv.assessment.permAccess", "You do not have permission to access this assessment.");
        }
        Optional<Assessment> assessmentOpt = assessmentRepository.findById(id);
        if (assessmentOpt.isEmpty()) {
            return "assessment-not-found";
        }
        Assessment assessment = assessmentOpt.get();
        model.addAttribute("assessment", assessment);
        model.addAttribute("qualifiedFeedback", qualifiedFeedbackService.ratings(id));
        model.addAttribute("canEditQualifiedFeedback", (authorizationService.isAdmin() || authorizationService.isInformationSecurityManager()) && !assessment.isClosed());
        // Sorted controls by name (uses frozen snapshot for closed assessments)
        List<SecurityControl> controls = new ArrayList<>(assessment.getEffectiveControls());
        controls.sort(Comparator.comparing(SecurityControl::getName, Comparator.nullsLast(String::compareTo)));
        model.addAttribute("controls", controls);
        // Sorted answers
        List<MaturityAnswer> answers = new ArrayList<>();
        if (assessment.getSecurityCatalog() != null && assessment.getSecurityCatalog().getMaturityModel() != null) {
            answers.addAll(assessment.getSecurityCatalog().getMaturityModel().getMaturityAnswers());
            answers.sort(Comparator.comparing(MaturityAnswer::getAnswer, Comparator.nullsLast(String::compareTo)));
        }
        model.addAttribute("answers", answers);

        // Add selected answers for each control
        Optional<AssessmentDetails> detailsOpt = assessmentDetailsService.findByAssessmentId(id);
        Map<Long, Long> controlAnswers = new HashMap<>();
        if (detailsOpt.isPresent()) {
            for (AssessmentControlAnswer aca : detailsOpt.get().getControlAnswers()) {
                if (aca.getSecurityControl() != null && aca.getMaturityAnswer() != null) {
                    controlAnswers.put(aca.getSecurityControl().getId(), aca.getMaturityAnswer().getId());
                }
            }
        }
        model.addAttribute("controlAnswers", controlAnswers);
        return "assessment-step-controls";
    }

    // POST handler for controls - saves answers and redirects to details page
    @PostMapping("/{id}/controls")
    public String handleAssessmentControls(@PathVariable Long id, @RequestParam MultiValueMap<String, String> params) {
        if (!authorizationService.canAnswerAssessment(id)) {
            throw denied("srv.assessment.permModify", "You do not have permission to modify this assessment.");
        }
        // Find details or create new
        Optional<AssessmentDetails> detailsOpt = assessmentDetailsService.findByAssessmentId(id);
        AssessmentDetails details;
        if (!detailsOpt.isPresent()) {
            Optional<Assessment> assessmentOpt = assessmentRepository.findById(id);
            if (!assessmentOpt.isPresent())
                return "redirect:/assessment/list";
            details = new AssessmentDetails();
            Set<Assessment> assessmentSet = new HashSet<>();
            assessmentSet.add(assessmentOpt.get());
            details.setAssessments(assessmentSet);
            details.setDate(LocalDate.now());
        } else {
            details = detailsOpt.get();
        }
        Set<AssessmentControlAnswer> answers = new HashSet<>();
        // Remove all previous answers for clean update
        for (Map.Entry<String, List<String>> entry : params.entrySet()) {
            String key = entry.getKey();
            if (key.startsWith("control_")) {
                try {
                    Long controlId = Long.parseLong(key.substring("control_".length()));
                    String answerIdStr = entry.getValue().get(0);
                    if (answerIdStr != null && !answerIdStr.isEmpty()) {
                        Long answerId = Long.parseLong(answerIdStr);
                        SecurityControl control = securityControlRepository.findById(controlId).orElse(null);
                        MaturityAnswer maturityAnswer = maturityAnswerRepository.findById(answerId).orElse(null);
                        if (control != null && maturityAnswer != null) {
                            AssessmentControlAnswer aca = new AssessmentControlAnswer(control, maturityAnswer);
                            aca = assessmentControlAnswerRepository.save(aca);
                            answers.add(aca);
                        }
                    }
                } catch (NumberFormatException e) {
                    // Ignore parse errors
                }
            }
        }
        details.setControlAnswers(answers);
        assessmentDetailsService.save(details);
        return "redirect:/assessment/" + id;
    }

    private MaturityAnswer findClosestMaturityAnswer(com.govinc.maturity.MaturityModel maturityModel,
            int percent) {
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

    private static class OrgServiceInheritance {
        private final MaturityAnswer answer;
        private final int percent;
        private final String orgServiceName;
        private final String comment;

        private OrgServiceInheritance(MaturityAnswer answer, int percent, String orgServiceName, String comment) {
            this.answer = answer;
            this.percent = percent;
            this.orgServiceName = orgServiceName;
            this.comment = comment;
        }
    }

    private Map<Long, OrgServiceInheritance> collectOrgServiceInheritance(Assessment assessment) {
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

    @GetMapping("/{id}")
    public String getAssessmentById(@PathVariable Long id, Model model) {
        // Authorization check
        if (!authorizationService.canAccessAssessment(id)) {
            throw denied("srv.assessment.permAccess", "You do not have permission to access this assessment.");
        }
        Optional<Assessment> assessmentOpt = assessmentRepository.findById(id);
        if (assessmentOpt.isPresent()) {
            Assessment assessment = assessmentOpt.get();
            model.addAttribute("assessment", assessment);
            model.addAttribute("qualifiedFeedback", qualifiedFeedbackService.ratings(id));

            // All security controls (uses frozen snapshot for closed assessments)
            List<SecurityControl> controls = new ArrayList<>(assessment.getEffectiveControls());
            controls.sort(Comparator.comparing(SecurityControl::getName, Comparator.nullsLast(String::compareTo)));
            model.addAttribute("controls", controls);
            // Also prepare controls sorted by 'reference' for template grouping
            List<SecurityControl> controlsByReference = new ArrayList<>(controls);
            controlsByReference.sort(Comparator.comparing(SecurityControl::getReference, Comparator.nullsLast(String::compareTo)));
            model.addAttribute("controlsByReference", controlsByReference);
            System.out.println("getAssessmentById, controls: " + controls.size());

            // Prepare maturity answers/answers by percent
            List<MaturityAnswer> maturityAnswers = new ArrayList<>();
            Map<Integer, String> percentToAnswer = new HashMap<>();
            if (assessment.getSecurityCatalog() != null && assessment.getSecurityCatalog().getMaturityModel() != null) {
                System.out.println(" maturity answers (1):  " + assessment.getSecurityCatalog().getMaturityModel().getMaturityAnswers().size());
                maturityAnswers.addAll(assessment.getSecurityCatalog().getMaturityModel().getMaturityAnswers());
                maturityAnswers
                        .sort(Comparator.comparing(MaturityAnswer::getAnswer, Comparator.nullsLast(String::compareTo)));
                for (MaturityAnswer ma : maturityAnswers) {
                    percentToAnswer.put(ma.getRating(), ma.getAnswer());
                }
            }
            model.addAttribute("maturityAnswers", maturityAnswers);

            // Retrieve existing details/answers
            Optional<AssessmentDetails> detailsOpt = assessmentDetailsService.findByAssessmentId(id);
            AssessmentDetails details = detailsOpt.orElse(null);
            Map<Long, AssessmentControlAnswer> localControlAnswers = new HashMap<>();
            if (details != null && details.getControlAnswers() != null) {
                for (AssessmentControlAnswer aca : details.getControlAnswers()) {
                    if (aca.getSecurityControl() != null) {
                        localControlAnswers.put(aca.getSecurityControl().getId(), aca);
                    }
                }
            }
            Map<Long, Boolean> controlNotApplicable = buildNotApplicableLookup(details);

            // Prepare output maps
            Map<Long, String> controlAnswers = new HashMap<>();
            Map<Long, Boolean> controlAnswerIsTakenOver = new HashMap<>();
            Map<Long, String> controlTakenOverOrgServiceName = new HashMap<>();
            Map<Long, Boolean> controlAnswerIsOverridden = new HashMap<>();
            List<AssessmentControlAnswer> answers = new ArrayList<>();

            Map<Long, OrgServiceInheritance> inheritedByControl = collectOrgServiceInheritance(assessment);

            // Main logic: iterate all controls, set answer with orgService inherited
            // PRECEDENCE
            boolean answersPersisted = false;
            Set<AssessmentControlAnswer> detailsAnswers = (details != null && details.getControlAnswers() != null)
                    ? new HashSet<>(details.getControlAnswers())
                    : new HashSet<>();

            // Gather comments as well - including org service comments
            Map<Long, String> controlComments = new HashMap<>();
            Map<Long, String> orgServiceControlComments = new HashMap<>();

            for (Map.Entry<Long, OrgServiceInheritance> entry : inheritedByControl.entrySet()) {
                String comment = entry.getValue().comment;
                if (comment != null && !comment.isEmpty()) {
                    orgServiceControlComments.put(entry.getKey(), comment);
                }
            }

            for (SecurityControl control : controls) {
                Long ctrlId = control.getId();

                if (isControlNotApplicable(controlNotApplicable, ctrlId)) {
                    controlAnswers.put(ctrlId, null);
                    controlAnswerIsTakenOver.put(ctrlId, Boolean.FALSE);
                    controlAnswerIsOverridden.put(ctrlId, Boolean.FALSE);
                    AssessmentControlAnswer aca = localControlAnswers.get(ctrlId);
                    if (aca != null && aca.getComment() != null) {
                        controlComments.put(ctrlId, aca.getComment());
                    }
                    continue;
                }
                
                // Check if there's an override for this control
                boolean hasOverride = localControlAnswers.containsKey(ctrlId) && localControlAnswers.get(ctrlId).getIsOverride();
                
                if (hasOverride) {
                    // User has overridden the org service answer
                    AssessmentControlAnswer aca = localControlAnswers.get(ctrlId);
                    if (aca.getMaturityAnswer() != null) {
                        controlAnswers.put(ctrlId, aca.getMaturityAnswer().getAnswer());
                    }
                    controlAnswerIsTakenOver.put(ctrlId, Boolean.FALSE); // Not taken over, overridden
                    controlAnswerIsOverridden.put(ctrlId, Boolean.TRUE);
                    if (aca.getComment() != null) {
                        controlComments.put(ctrlId, aca.getComment());
                    }
                    // If this control has an org service answer that was overridden, keep the org service name visible
                    if (inheritedByControl.containsKey(ctrlId)) {
                        controlTakenOverOrgServiceName.put(ctrlId, inheritedByControl.get(ctrlId).orgServiceName);
                    }
                } else if (inheritedByControl.containsKey(ctrlId)) {
                    OrgServiceInheritance inh = inheritedByControl.get(ctrlId);
                    controlAnswerIsTakenOver.put(ctrlId, Boolean.TRUE);
                    controlTakenOverOrgServiceName.put(ctrlId, inh.orgServiceName);
                    controlAnswerIsOverridden.put(ctrlId, Boolean.FALSE);

                    if (assessment.isClosed() && localControlAnswers.containsKey(ctrlId)) {
                        // Closed assessment: use the frozen stored value; never overwrite with live org service data.
                        AssessmentControlAnswer aca = localControlAnswers.get(ctrlId);
                        controlAnswers.put(ctrlId, aca.getMaturityAnswer() != null ? aca.getMaturityAnswer().getAnswer() : inh.answer.getAnswer());
                        String comment = aca.getComment();
                        if (comment != null && !comment.isEmpty()) {
                            controlComments.put(ctrlId, comment);
                        } else if (orgServiceControlComments.containsKey(ctrlId)) {
                            controlComments.put(ctrlId, orgServiceControlComments.get(ctrlId));
                        }
                    } else {
                        // Open assessment (or closed without a stored value): use live inherited value.
                        controlAnswers.put(ctrlId, inh.answer.getAnswer());
                        if (!assessment.isClosed() && details != null) {
                            AssessmentControlAnswer existing = localControlAnswers.get(ctrlId);
                            if (existing != null) {
                                Long existingAnswerId = existing.getMaturityAnswer() != null
                                        ? existing.getMaturityAnswer().getId()
                                        : null;
                                Long inheritedAnswerId = inh.answer.getId();
                                if (!Objects.equals(existingAnswerId, inheritedAnswerId)) {
                                    existing.setMaturityAnswer(inh.answer);
                                    detailsAnswers.add(existing);
                                    answersPersisted = true;
                                }
                            } else {
                                AssessmentControlAnswer aca = new AssessmentControlAnswer(control, inh.answer);
                                aca = assessmentControlAnswerRepository.save(aca);
                                detailsAnswers.add(aca);
                                answersPersisted = true;
                                localControlAnswers.put(ctrlId, aca);
                            }
                        }
                        // Try to fetch the comment from local (user) answer if exists, else use org service comment
                        if (localControlAnswers.containsKey(ctrlId)) {
                            String comment = localControlAnswers.get(ctrlId).getComment();
                            if (comment != null && !comment.isEmpty()) {
                                controlComments.put(ctrlId, comment);
                            } else if (orgServiceControlComments.containsKey(ctrlId)) {
                                controlComments.put(ctrlId, orgServiceControlComments.get(ctrlId));
                            }
                        } else if (orgServiceControlComments.containsKey(ctrlId)) {
                            controlComments.put(ctrlId, orgServiceControlComments.get(ctrlId));
                        }
                    }
                } else if (localControlAnswers.containsKey(ctrlId)) {
                    AssessmentControlAnswer aca = localControlAnswers.get(ctrlId);
                    if (aca.getMaturityAnswer() != null) {
                        controlAnswers.put(ctrlId, aca.getMaturityAnswer().getAnswer());
                    } else {
                        controlAnswers.put(ctrlId, null);
                    }
                    controlAnswerIsTakenOver.put(ctrlId, Boolean.FALSE);
                    controlAnswerIsOverridden.put(ctrlId, Boolean.FALSE);
                    // Populate comment
                    if (aca.getComment() != null) {
                        controlComments.put(ctrlId, aca.getComment());
                    }
                } else {
                    controlAnswers.put(ctrlId, null);
                    controlAnswerIsTakenOver.put(ctrlId, Boolean.FALSE);
                    controlAnswerIsOverridden.put(ctrlId, Boolean.FALSE);
                }
            }
            
            // Save auto-assigned inherited answers if any were added
            if (answersPersisted && details != null) {
                Set<AssessmentControlAnswer> mergedAnswers = new HashSet<>(details.getControlAnswers());
                for (AssessmentControlAnswer newAca : detailsAnswers) {
                    boolean found = false;
                    for (AssessmentControlAnswer existingAca : mergedAnswers) {
                        if (existingAca.getSecurityControl() != null && newAca.getSecurityControl() != null &&
                            existingAca.getSecurityControl().getId().equals(newAca.getSecurityControl().getId())) {
                            // Same control: update maturity answer if changed
                            if (existingAca.getMaturityAnswer() != null && newAca.getMaturityAnswer() != null &&
                                !existingAca.getMaturityAnswer().getId().equals(newAca.getMaturityAnswer().getId())) {
                                existingAca.setMaturityAnswer(newAca.getMaturityAnswer());
                            } else if (existingAca.getMaturityAnswer() == null && newAca.getMaturityAnswer() != null) {
                                existingAca.setMaturityAnswer(newAca.getMaturityAnswer());
                            }
                            found = true;
                            break;
                        }
                    }
                    if (!found) {
                        mergedAnswers.add(newAca);
                    }
                }
                details.setControlAnswers(mergedAnswers);
                assessmentDetailsService.save(details);
            }
            
            // For backward compatibility in template, still give list of "answers" from
            // local answers only
            answers.addAll(localControlAnswers.values());

            model.addAttribute("answers", answers);
            model.addAttribute("controlAnswers", controlAnswers);
            model.addAttribute("controlComments", controlComments);
                model.addAttribute("controlNotApplicable", controlNotApplicable);
            model.addAttribute("controlAnswerIsTakenOver", controlAnswerIsTakenOver);
            model.addAttribute("controlTakenOverOrgServiceName", controlTakenOverOrgServiceName);
            model.addAttribute("controlAnswerIsOverridden", controlAnswerIsOverridden);
            model.addAttribute("orgServiceControlComments", orgServiceControlComments);

                // Summary table by answer type (catalog-scoped)
                Set<Long> catalogMaturityAnswerIds = maturityAnswers.stream()
                    .map(MaturityAnswer::getId)
                    .filter(Objects::nonNull)
                    .collect(Collectors.toSet());
                model.addAttribute("answerSummary",
                    assessmentDetailsService.computeAnswerSummary(details, catalogMaturityAnswerIds));

            // --- Pass securityControlDomains: all unique domains of controls in this
            // catalog ---
            List<SecurityControlDomain> securityControlDomains = controls.stream()
                    .map(SecurityControl::getSecurityControlDomain)
                    .filter(Objects::nonNull)
                    .distinct()
                    .collect(Collectors.toList());
            model.addAttribute("securityControlDomains", securityControlDomains);
            // Also pass orgServices for details view
            model.addAttribute("orgServices", assessment.getOrgServices());
            // Pass details object to template for completedDate access
            model.addAttribute("details", details);
                model.addAttribute("creationDateDisplay", formatFriendlyDate(assessment.getCreationDate()));
                model.addAttribute("closeDateDisplay", formatFriendlyDate(assessment.getCloseDate()));
                model.addAttribute("completedDateDisplay",
                    details != null ? formatFriendlyDate(details.getCompletedDate()) : "");

            // Pass authorization info for UI restrictions
            Role currentRole = authorizationService.getCurrentUserRole();
            boolean isAdminOrISM = authorizationService.isAdmin() || authorizationService.isInformationSecurityManager();
            boolean canManageAssessors = currentRole == Role.ASSESSMENT_DELEGATE && assessment.isOpen();
            model.addAttribute("isAdminOrISM", isAdminOrISM);
            model.addAttribute("isAssessor", currentRole == Role.ASSESSOR);
            model.addAttribute("canManageAssessors", canManageAssessors);
            model.addAttribute("canSetNotApplicable", isStrictInformationSecurityManager() && assessment.isOpen());

            // Pass governance projects for task creation and all users for interviewee modal
            model.addAttribute("governanceProjects", governanceProjectRepository.findAll());
            model.addAttribute("allUsers", userRepository.findAll());

            // Stereotypes: force-initialize lazy collection, then pass assigned ones and all available for the catalog
            List<AssessmentStereotype> assignedStereotypesList = new ArrayList<>(assessment.getStereotypes());
            model.addAttribute("assessmentStereotypes", assignedStereotypesList);
            Long catalogId = assessment.getSecurityCatalog() != null ? assessment.getSecurityCatalog().getId() : null;
            List<AssessmentStereotype> availableStereotypes = catalogId != null
                    ? assessmentStereotypeRepository.findBySecurityCatalogId(catalogId)
                    : new ArrayList<>();
            model.addAttribute("availableStereotypes", availableStereotypes);
            // Simple DTOs for safe inline-JS serialization (avoid serializing nested JPA entities)
            List<Map<String, Object>> availableStereotypesData = availableStereotypes.stream().map(st -> {
                Map<String, Object> m = new java.util.LinkedHashMap<>();
                m.put("id", st.getId());
                m.put("name", st.getName());
                m.put("description", st.getDescription() != null ? st.getDescription() : "");
                return m;
            }).collect(Collectors.toList());
            Set<Long> assignedStereotypeIds = assignedStereotypesList.stream()
                    .map(AssessmentStereotype::getId)
                    .collect(Collectors.toSet());
            model.addAttribute("availableStereotypesData", availableStereotypesData);
            model.addAttribute("assignedStereotypeIds", assignedStereotypeIds);

            // Current user info for creator/ISM permission checks
            User currentUser = null;
            try { currentUser = authorizationService.getCurrentUser(); } catch (Exception ignored) {}
            final User finalCurrentUser = currentUser;
            boolean isCreator = finalCurrentUser != null && assessment.getCreatedBy() != null
                    && assessment.getCreatedBy().getId().equals(finalCurrentUser.getId());
            boolean isAssignedISM = isAdminOrISM && finalCurrentUser != null
                    && assessment.getUsers() != null
                    && assessment.getUsers().stream().anyMatch(u -> finalCurrentUser.getId().equals(u.getId()));
            boolean isCreatorOrAssignedISM = isCreator || isAssignedISM;
            boolean isAssignedInterviewee = finalCurrentUser != null
                    && assessment.getInterviewees() != null
                    && assessment.getInterviewees().stream().anyMatch(u -> finalCurrentUser.getId().equals(u.getId()));
            // Controls can be edited: OPEN state (all), REVIEW state (admin/ISM only)
            boolean canEditControls = assessment.isOpen() || (assessment.isReview() && isAdminOrISM);
            model.addAttribute("isCreatorOrAssignedISM", isCreatorOrAssignedISM);
            model.addAttribute("isAssignedInterviewee", isAssignedInterviewee);
            model.addAttribute("canEditControls", canEditControls);
            model.addAttribute("currentUserDisplayName",
                    finalCurrentUser != null && finalCurrentUser.getName() != null ? finalCurrentUser.getName() : "");

            // Compliance check score calculation
            if (assessment.getComplianceCheck() != null && details != null) {
                ComplianceCheck cc = assessment.getComplianceCheck();
                Set<Long> catalogControlIds = new java.util.LinkedHashSet<>();
                for (SecurityControl sc : assessment.getEffectiveControls()) {
                    catalogControlIds.add(sc.getId());
                }
                Set<Long> excludedControlIds = new java.util.LinkedHashSet<>();
                if (details.getControlAnswers() != null) {
                    for (AssessmentControlAnswer aca : details.getControlAnswers()) {
                        if (aca.getSecurityControl() != null
                                && Boolean.TRUE.equals(aca.getIsNotApplicable())) {
                            excludedControlIds.add(aca.getSecurityControl().getId());
                        }
                    }
                }
                List<AssessmentControlAnswer> answerList = new ArrayList<>();
                int answered = 0;
                double scoreSum = 0;
                int scoreCount = 0;
                if (details.getControlAnswers() != null) {
                    for (AssessmentControlAnswer aca : details.getControlAnswers()) {
                        if (aca.getSecurityControl() != null
                                && catalogControlIds.contains(aca.getSecurityControl().getId())
                                && !Boolean.TRUE.equals(aca.getIsNotApplicable())) {
                            answerList.add(aca);
                            answered++;
                            if (aca.getMaturityAnswer() != null) {
                                scoreSum += aca.getMaturityAnswer().getRating();
                                scoreCount++;
                            }
                        }
                    }
                }
                double avgScore = scoreCount > 0 ? scoreSum / scoreCount : 0.0;
                int applicableControls = Math.max(0, catalogControlIds.size() - excludedControlIds.size());
                double coverage = applicableControls == 0 ? 0.0 : (answered * 100.0 / applicableControls);
                // Evaluate thresholds
                boolean compliant = !answerList.isEmpty();
                List<Map<String, Object>> thresholdResults = new ArrayList<>();
                if (cc.getThresholds() != null) {
                    for (ComplianceThreshold t : cc.getThresholds()) {
                        boolean passed = false;
                        if (!answerList.isEmpty()) {
                            if ("ALL_ABOVE".equals(t.getType())) {
                                passed = answerList.stream()
                                        .allMatch(a2 -> a2.getMaturityAnswer() != null && a2.getMaturityAnswer().getRating() >= t.getValue());
                            } else if ("AVERAGE_ABOVE".equals(t.getType())) {
                                passed = avgScore >= t.getValue();
                            }
                        }
                        if (!passed) compliant = false;
                        Map<String, Object> td = new LinkedHashMap<>();
                        td.put("description", t.getRuleDescription());
                        td.put("type", t.getType());
                        td.put("value", t.getValue());
                        td.put("passed", passed);
                        thresholdResults.add(td);
                    }
                }
                model.addAttribute("complianceCheck", cc);
                model.addAttribute("complianceCompliant", compliant);
                model.addAttribute("complianceAvgScore", Math.round(avgScore * 10.0) / 10.0);
                model.addAttribute("complianceCoverage", Math.round(coverage * 10.0) / 10.0);
                model.addAttribute("complianceThresholdResults", thresholdResults);
            }

            return "assessment-details";
        } else {
            return "assessment-not-found";
        }
    }

    static class OrgServiceInfo {
        final MaturityAnswer answer;
        final String orgServiceName;

        public OrgServiceInfo(MaturityAnswer a, String orgServiceName) {
            this.answer = a;
            this.orgServiceName = orgServiceName;
        }

    }

    private String formatFriendlyDate(LocalDate date) {
        return date != null ? date.format(FRIENDLY_DATE_FORMATTER) : "";
    }

    private boolean isStrictInformationSecurityManager() {
        return authorizationService.getCurrentUserRole() == Role.INFORMATION_SECURITY_MANAGER;
    }

    private Map<Long, Boolean> buildNotApplicableLookup(AssessmentDetails details) {
        Map<Long, Boolean> map = new HashMap<>();
        if (details == null || details.getControlAnswers() == null) {
            return map;
        }
        for (AssessmentControlAnswer a : details.getControlAnswers()) {
            if (a.getSecurityControl() == null || a.getSecurityControl().getId() == null) {
                continue;
            }
            if (Boolean.TRUE.equals(a.getIsNotApplicable())) {
                map.put(a.getSecurityControl().getId(), true);
            }
        }
        return map;
    }

    private boolean isControlNotApplicable(Map<Long, Boolean> notApplicableByControl, Long controlId) {
        return controlId != null
                && notApplicableByControl != null
                && Boolean.TRUE.equals(notApplicableByControl.get(controlId));
    }

    /** Public wrapper around the private {@link #buildUpdatePayload(Long)} so
     *  the bulk Excel-import path can broadcast one SSE update at the end of
     *  the run instead of paying for one per row. */
    public Map<String, Object> buildUpdatePayloadPublic(Long assessmentId) {
        return buildUpdatePayload(assessmentId);
    }

    /** Public accessor for the set of SecurityControl IDs that are currently
     *  inherited (taken-over) from an assigned org service in the given
     *  assessment. Used by the Excel-import path to decide whether an imported
     *  row must be flagged {@code isOverride=true} so the view-time
     *  inheritance auto-reset does not silently revert the imported answer
     *  back to the org-service value. */
    public Set<Long> inheritedControlIds(Long assessmentId) {
        if (assessmentId == null) return java.util.Collections.emptySet();
        Optional<Assessment> aOpt = assessmentRepository.findById(assessmentId);
        if (aOpt.isEmpty()) return java.util.Collections.emptySet();
        return new HashSet<>(collectOrgServiceInheritance(aOpt.get()).keySet());
    }

    // Save/update answer for a single control (AJAX POST from UI)
    @PostMapping("/{id}/answer")
    @ResponseBody
    public String saveAnswer(@PathVariable Long id, @RequestParam Long controlId, @RequestParam Long answerId,
                             @RequestParam(required = false) Boolean isOverride) {
        // Authorization check
        if (!authorizationService.canAnswerAssessment(id)) {
            return "forbidden";
        }
        Optional<AssessmentDetails> detailsOpt = assessmentDetailsService.findByAssessmentId(id);
        AssessmentDetails details = null;
        if (!detailsOpt.isPresent()) {
            // Try to find the assessment:
            Optional<Assessment> assessmentOpt = assessmentRepository.findById(id);
            if (!assessmentOpt.isPresent())
                return "fail";
            details = new AssessmentDetails();
            // Link this details entity to the assessment
            Set<Assessment> assessmentSet = new HashSet<>();
            assessmentSet.add(assessmentOpt.get());
            details.setAssessments(assessmentSet);
            details.setDate(LocalDate.now());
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
        SecurityControl control = securityControlRepository.findById(controlId).orElse(null);
        MaturityAnswer maturityAnswer = maturityAnswerRepository.findById(answerId).orElse(null);
        if (control == null || maturityAnswer == null)
            return "fail";

        if (found == null) {
            found = new AssessmentControlAnswer(control, maturityAnswer);
            // If an explicit isOverride flag was provided, honor it
            if (Boolean.TRUE.equals(isOverride)) {
                found.setIsOverride(true);
            }
            found.setIsNotApplicable(false);
            found = assessmentControlAnswerRepository.save(found);
            answers.add(found);
        } else {
            if (Boolean.TRUE.equals(found.getIsNotApplicable())) {
                return "not_applicable";
            }
            found.setMaturityAnswer(maturityAnswer);
            // Only update override flag if caller provided it, otherwise keep existing
            if (isOverride != null) {
                found.setIsOverride(Boolean.TRUE.equals(isOverride));
            }
            found.setIsNotApplicable(false);
            found = assessmentControlAnswerRepository.save(found);
        }
        // Only update the modified/new answer, do NOT replace the set with only one
        // answer
        assessmentDetailsService.save(details);
        assessmentSseService.broadcast(id, "update", buildUpdatePayload(id));
        return "ok";
    }

    // Save/update comment for a single control (AJAX PUT from UI)
    @PutMapping("/{assessmentId}/control/{controlId}/comment")
    @ResponseBody
    public String saveComment(@PathVariable Long assessmentId, @PathVariable Long controlId, @RequestBody Map<String, String> body) {
        // Authorization check
        if (!authorizationService.canAnswerAssessment(assessmentId)) {
            return "forbidden";
        }
        String comment = body.get("comment");
        Optional<AssessmentDetails> detailsOpt = assessmentDetailsService.findByAssessmentId(assessmentId);
        AssessmentDetails details = null;
        if (!detailsOpt.isPresent() || !isOwnedByAssessment(detailsOpt.get(), assessmentId)) {
            // Try to find the assessment:
            Optional<Assessment> assessmentOpt = assessmentRepository.findById(assessmentId);
            if (!assessmentOpt.isPresent())
                return "fail";
            details = new AssessmentDetails();
            Set<Assessment> assessmentSet = new HashSet<>();
            assessmentSet.add(assessmentOpt.get());
            details.setAssessments(assessmentSet);
            details.setDate(LocalDate.now());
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
        SecurityControl control = securityControlRepository.findById(controlId).orElse(null);
        if (control == null)
            return "fail";
        if (found == null) {
            // A comment with no answer: create a dummy with null maturity answer
            found = new AssessmentControlAnswer(control, null, comment);
            found = assessmentControlAnswerRepository.save(found);
            answers.add(found);
        } else {
            if (Boolean.TRUE.equals(found.getIsNotApplicable())) {
                return "not_applicable";
            }
            found.setComment(comment);
            found = assessmentControlAnswerRepository.save(found);
        }
        assessmentDetailsService.save(details);
        assessmentSseService.broadcast(assessmentId, "update", buildUpdatePayload(assessmentId));
        return "ok";
    }

    // Finalize assessment (POST) - Only ADMIN and INFORMATION_SECURITY_MANAGER can finalize
    @PostMapping("/{id}/finalize")
    public String finalizeAssessment(@PathVariable Long id) {
        // Only ADMIN and INFORMATION_SECURITY_MANAGER can finalize
        boolean isAdmin = authorizationService.isAdmin();
        boolean isISM = authorizationService.isInformationSecurityManager();
        if (!isAdmin && !isISM) {
            throw denied("srv.assessment.permFinalize", "You do not have permission to finalize assessments.");
        }

        Optional<Assessment> assessmentOpt = assessmentRepository.findById(id);
        if (assessmentOpt.isPresent()) {
            doFinalizeAssessment(assessmentOpt.get(), id);
        }
        return "redirect:/assessment/" + id;
    }

    // Shared finalize logic: CLOSED state, snapshot, org-service freeze
    private void doFinalizeAssessment(Assessment assessment, Long id) {
        assessment.setStatus(AssessmentStatus.CLOSED);
        assessment.setCloseDate(LocalDate.now());
        try { assessment.setClosedBy(authorizationService.getCurrentUser()); } catch (Exception ignored) {}
        if (assessment.getSecurityCatalog() != null) {
            assessment.setSnapshotControls(
                new java.util.HashSet<>(assessment.getSecurityCatalog().getSecurityControls()));
        }
        Map<Long, OrgServiceInheritance> inheritedAtClose = collectOrgServiceInheritance(assessment);
        if (!inheritedAtClose.isEmpty()) {
            Optional<AssessmentDetails> closeDetailsOpt = assessmentDetailsService.findByAssessmentId(id);
            AssessmentDetails closeDetails;
            if (closeDetailsOpt.isPresent()) {
                closeDetails = closeDetailsOpt.get();
            } else {
                closeDetails = new AssessmentDetails();
                Set<Assessment> aSet = new HashSet<>();
                aSet.add(assessment);
                closeDetails.setAssessments(aSet);
                closeDetails.setDate(LocalDate.now());
            }
            Map<Long, AssessmentControlAnswer> closeAnswersMap = new HashMap<>();
            for (AssessmentControlAnswer aca : closeDetails.getControlAnswers()) {
                if (aca.getSecurityControl() != null) {
                    closeAnswersMap.put(aca.getSecurityControl().getId(), aca);
                }
            }
            boolean closeChanged = false;
            for (Map.Entry<Long, OrgServiceInheritance> entry : inheritedAtClose.entrySet()) {
                Long ctrlId = entry.getKey();
                OrgServiceInheritance inh = entry.getValue();
                AssessmentControlAnswer existing = closeAnswersMap.get(ctrlId);
                if (existing != null && Boolean.TRUE.equals(existing.getIsOverride())) {
                    continue;
                }
                if (existing != null && Boolean.TRUE.equals(existing.getIsNotApplicable())) {
                    continue;
                }
                if (existing != null) {
                    Long existingAnswerId = existing.getMaturityAnswer() != null ? existing.getMaturityAnswer().getId() : null;
                    Long inheritedAnswerId = inh.answer != null ? inh.answer.getId() : null;
                    if (!Objects.equals(existingAnswerId, inheritedAnswerId)) {
                        existing.setMaturityAnswer(inh.answer);
                        closeChanged = true;
                    }
                } else {
                    SecurityControl ctrl = securityControlRepository.findById(ctrlId).orElse(null);
                    if (ctrl != null) {
                        AssessmentControlAnswer newAca = new AssessmentControlAnswer(ctrl, inh.answer, inh.comment);
                        newAca = assessmentControlAnswerRepository.save(newAca);
                        closeDetails.getControlAnswers().add(newAca);
                        closeChanged = true;
                    }
                }
            }
            if (closeChanged || !closeDetailsOpt.isPresent()) {
                assessmentDetailsService.save(closeDetails);
            }
        }
        assessmentRepository.save(assessment);
        Optional<AssessmentDetails> detailsOpt = assessmentDetailsService.findByAssessmentId(id);
        if (detailsOpt.isPresent()) {
            AssessmentDetails details = detailsOpt.get();
            details.setCompletedDate(LocalDate.now());
            assessmentDetailsService.save(details);
        }
    }


    // Change assessment status: OPENâ†’REVIEW (for creator/assigned ISM), REVIEWâ†’CLOSED (full close)
    @PostMapping("/{id}/change-status")
    public String changeAssessmentStatus(@PathVariable Long id,
                                         @RequestParam(value = "newStatus", required = false) String newStatus) {
        Optional<Assessment> assessmentOpt = assessmentRepository.findById(id);
        if (assessmentOpt.isEmpty()) return "redirect:/assessment/" + id;
        Assessment assessment = assessmentOpt.get();

        boolean isAdmin = authorizationService.isAdmin();
        boolean isISM = authorizationService.isInformationSecurityManager();
        boolean isAdminOrISM = isAdmin || isISM;
        User currentUser = null;
        try { currentUser = authorizationService.getCurrentUser(); } catch (Exception ignored) {}
        final User cu = currentUser;
        boolean isCreator = cu != null && assessment.getCreatedBy() != null
                && assessment.getCreatedBy().getId().equals(cu.getId());
        boolean isAssignedISM = isAdminOrISM && cu != null
                && assessment.getUsers() != null
                && assessment.getUsers().stream().anyMatch(u -> cu.getId().equals(u.getId()));
        if (!isCreator && !isAssignedISM) {
            throw denied("srv.assessment.permChangeStatus", "You do not have permission to change assessment status.");
        }

        // If no newStatus param (legacy call), fall back to forward progression
        if (newStatus == null || newStatus.isBlank()) {
            if (assessment.isOpen()) {
                moveToReview(assessment);
            } else if (assessment.isReview()) {
                doFinalizeAssessment(assessment, id);
            }
            return "redirect:/assessment/" + id;
        }

        AssessmentStatus targetStatus;
        try {
            targetStatus = AssessmentStatus.valueOf(newStatus.trim().toUpperCase());
        } catch (IllegalArgumentException e) {
            return "redirect:/assessment/" + id;
        }

        if (targetStatus == assessment.getStatus()) {
            return "redirect:/assessment/" + id;
        }

        if (targetStatus == AssessmentStatus.CLOSED) {
            doFinalizeAssessment(assessment, id);
        } else {
            // Reverting away from CLOSED: clear close date and closedBy
            if (assessment.getStatus() == AssessmentStatus.CLOSED) {
                assessment.setCloseDate(null);
                assessment.setClosedBy(null);
            }
            if (targetStatus == AssessmentStatus.REVIEW) {
                moveToReview(assessment);
            } else {
                assessment.setStatus(targetStatus);
                assessmentRepository.save(assessment);
            }
        }
        return "redirect:/assessment/" + id;
    }

    // Sets REVIEW and creates a review task for the assessment creator
    private void moveToReview(Assessment assessment) {
        assessment.setStatus(AssessmentStatus.REVIEW);
        assessmentRepository.save(assessment);
        if (assessment.getCreatedBy() != null) {
            governanceTaskService.createAssessmentReviewTask(assessment);
        }
    }

    // Ready for Review: interviewee-initiated OPENâ†’REVIEW
    @PostMapping("/{id}/ready-for-review")
    public String readyForReview(@PathVariable Long id) {
        Optional<Assessment> assessmentOpt = assessmentRepository.findById(id);
        if (assessmentOpt.isEmpty()) return "redirect:/assessment/" + id;
        Assessment assessment = assessmentOpt.get();
        if (!assessment.isOpen()) return "redirect:/assessment/" + id;

        User cu = null;
        try { cu = authorizationService.getCurrentUser(); } catch (Exception ignored) {}
        if (cu == null) throw denied("srv.assessment.notAuthenticated", "Not authenticated.");
        boolean isAdminOrISM = authorizationService.isAdmin() || authorizationService.isInformationSecurityManager();
        final User finalCu = cu;
        boolean isInterviewee = assessment.getInterviewees() != null
                && assessment.getInterviewees().stream().anyMatch(u -> finalCu.getId().equals(u.getId()));
        if (!isAdminOrISM && !isInterviewee) {
            throw denied("srv.assessment.permChangeStatus", "You do not have permission to change assessment status.");
        }
        moveToReview(assessment);
        return "redirect:/assessment/" + id;
    }

    // Re-open assessment (POST) - Only ADMIN and INFORMATION_SECURITY_MANAGER can re-open
    @PostMapping("/{id}/reopen")
    @ResponseBody
    public ResponseEntity<Void> reopenAssessment(@PathVariable Long id) {
        boolean isAdmin = authorizationService.isAdmin();
        boolean isISM = authorizationService.isInformationSecurityManager();
        if (!isAdmin && !isISM) {
            throw denied("srv.assessment.permReopen", "You do not have permission to re-open assessments.");
        }

        Optional<Assessment> assessmentOpt = assessmentRepository.findById(id);
        if (assessmentOpt.isPresent()) {
            Assessment assessment = assessmentOpt.get();
            assessment.setStatus(AssessmentStatus.OPEN);
            assessment.setCloseDate(null);
            // Clear the frozen snapshot so the assessment uses live catalog controls again
            assessment.getSnapshotControls().clear();
            assessmentRepository.save(assessment);
        }
        return ResponseEntity.ok().build();
    }

    // Delete assessment (POST)
    @PostMapping("/{id}/delete")
    @org.springframework.transaction.annotation.Transactional
    public String deleteAssessment(@PathVariable Long id) {
        // Authorization check: only ADMIN and ISM can delete
        if (!authorizationService.canDeleteAssessment(id)) {
            throw denied("srv.assessment.permDelete", "You do not have permission to delete assessments.");
        }
        // Remove assessment reference from all AssessmentDetails entities before
        // deleting
        Assessment assessment = assessmentRepository.findById(id).orElse(null);
        if (assessment != null) {
            List<AssessmentDetails> detailsList = assessmentDetailsService.findAll();
            for (AssessmentDetails details : detailsList) {
                if (details.getAssessments().contains(assessment)) {
                    details.getAssessments().remove(assessment);
                    assessmentDetailsService.save(details);
                }
            }
            governanceTaskRepository.clearAssessmentReferences(id);
            assessmentRepository.delete(assessment);
        }
        return "redirect:/assessment/list";
    }

    // Rename assessment (AJAX POST)
    @PostMapping("/{id}/rename")
    @ResponseBody
    public ResponseEntity<Map<String, String>> renameAssessment(@PathVariable Long id, @RequestBody Map<String, String> body) {
        if (!authorizationService.isAdmin() && !authorizationService.isInformationSecurityManager()) {
            return ResponseEntity.status(403).body(Map.of("error", msg.getOrDefault("srv.common.forbidden", "Forbidden")));
        }
        String newName = body.get("name");
        if (newName == null || newName.trim().isEmpty()) {
            return ResponseEntity.badRequest().body(Map.of("error", msg.getOrDefault("srv.assessment.nameEmpty", "Name must not be empty")));
        }
        Optional<Assessment> opt = assessmentRepository.findById(id);
        if (opt.isEmpty()) return ResponseEntity.notFound().build();
        Assessment assessment = opt.get();
        assessment.setName(newName.trim());
        assessmentRepository.save(assessment);
        return ResponseEntity.ok(Map.of("name", assessment.getName()));
    }

    // Set stereotypes for an assessment (AJAX PUT)
    @PutMapping("/{id}/stereotypes")
    @ResponseBody
    public ResponseEntity<Void> setStereotypes(@PathVariable Long id, @RequestBody List<Long> stereotypeIds) {
        if (!authorizationService.isAdmin() && !authorizationService.isInformationSecurityManager()) {
            return ResponseEntity.status(403).build();
        }
        Optional<Assessment> opt = assessmentRepository.findById(id);
        if (opt.isEmpty()) return ResponseEntity.notFound().build();
        Assessment assessment = opt.get();
        Set<AssessmentStereotype> chosen = new HashSet<>();
        for (Long sid : stereotypeIds) {
            assessmentStereotypeRepository.findById(sid).ifPresent(chosen::add);
        }
        assessment.setStereotypes(chosen);
        assessmentRepository.save(assessment);
        return ResponseEntity.ok().build();
    }

    /** An assessment without a single answer has no details row yet: reports are then built from an empty, unsaved one. */
    private AssessmentDetails emptyDetailsFor(Assessment assessment) {
        AssessmentDetails empty = new AssessmentDetails();
        Set<Assessment> assessments = new HashSet<>();
        assessments.add(assessment);
        empty.setAssessments(assessments);
        empty.setDate(LocalDate.now());
        return empty;
    }

    @GetMapping("/{id}/word-report-progress")
    @ResponseBody
    public Map<String, Object> getWordReportProgress(@PathVariable Long id) {
        if (authorizationService.isAssessor()) {
            throw denied("srv.assessment.assessorNoReports", "Assessors are not allowed to generate reports.");
        }
        ReportProgress progress = assessmentReporterWord.getProgress(id);
        Map<String, Object> response = new HashMap<>();
        response.put("percent", progress.getPercent());
        response.put("status", progress.getStatus());
        return response;
    }

    @GetMapping("/{id}/word-report")
    public ResponseEntity<byte[]> downloadWordReport(@PathVariable Long id) {
        // Authorization check
        if (!authorizationService.canAccessAssessment(id) || authorizationService.isAssessor()) {
            throw denied("srv.assessment.permDownloadReport", "You do not have permission to download this assessment report.");
        }
        
        Optional<Assessment> assessmentOpt = assessmentRepository.findById(id);
        Optional<AssessmentDetails> detailsOpt = assessmentDetailsService.findByAssessmentId(id);
        if (assessmentOpt.isEmpty()) {
            
            return ResponseEntity.notFound().build();
        }
        Assessment assessment = assessmentOpt.get();
        AssessmentDetails details = detailsOpt.orElseGet(() -> emptyDetailsFor(assessment));
        List<User> users = assessment.getUsers() != null ? new ArrayList<>(assessment.getUsers()) : new ArrayList<>();
        OrgUnit orgUnit = assessment.getOrgUnit();
        List<AssessmentControlAnswer> answers = (details.getControlAnswers() != null)
                ? new ArrayList<>(details.getControlAnswers())
                : new ArrayList<>();
        
        // Retrieve template path from OrganisationDetails if available
        String templatePath = null;
        try {
            com.govinc.entity.OrganisationDetails orgDetails = organisationDetailsRepository.findAll().stream().findFirst().orElse(null);
            if (orgDetails != null && orgDetails.getWordTemplatePath() != null && !orgDetails.getWordTemplatePath().isEmpty()) {
                java.io.File templateFile = new java.io.File(orgDetails.getWordTemplatePath());
                if (templateFile.exists()) {
                    templatePath = orgDetails.getWordTemplatePath();
                    System.out.println("[AssessmentController] Using template from OrganisationDetails: " + templatePath);
                } else {
                    System.out.println("[AssessmentController] Template file not found at: " + orgDetails.getWordTemplatePath());
                }
            }
        } catch (Exception e) {
            System.err.println("[AssessmentController] Error retrieving template path: " + e.getMessage());
        }
        
        try {
            byte[] wordBytes = assessmentReporterWord.createWordReport(assessment, details, users, orgUnit, answers, templatePath);
            return ResponseEntity.ok()
                    .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=assessment_" + id + ".docx")
                    .contentType(MediaType
                            .parseMediaType("application/vnd.openxmlformats-officedocument.wordprocessingml.document"))
                    .body(wordBytes);
        } catch (Exception e) {
            e.printStackTrace();
            byte[] failBytes = ("Error creating Word document: " + e.getMessage()).getBytes(StandardCharsets.UTF_8);
            return ResponseEntity.internalServerError()
                    .contentType(MediaType.APPLICATION_OCTET_STREAM)
                    .body(failBytes);
        }
    }

    // Download PDF using iText (via AssessmentReporter)
    @GetMapping("/{id}/report")
    public ResponseEntity<byte[]> downloadReport(@PathVariable Long id) {
        // Authorization check
        if (!authorizationService.canAccessAssessment(id) || authorizationService.isAssessor()) {
            throw denied("srv.assessment.permDownloadReport", "You do not have permission to download this assessment report.");
        }
        Optional<Assessment> assessmentOpt = assessmentRepository.findById(id);
        Optional<AssessmentDetails> detailsOpt = assessmentDetailsService.findByAssessmentId(id);
        if (assessmentOpt.isEmpty()) {
            return ResponseEntity.notFound().build();
        }
        Assessment assessment = assessmentOpt.get();
        AssessmentDetails details = detailsOpt.orElseGet(() -> emptyDetailsFor(assessment));
        List<User> users = assessment.getUsers() != null ? new ArrayList<>(assessment.getUsers()) : new ArrayList<>();
        OrgUnit orgUnit = assessment.getOrgUnit();
        List<AssessmentControlAnswer> answers = (details.getControlAnswers() != null)
                ? new ArrayList<>(details.getControlAnswers())
                : new ArrayList<>();
        try {
            byte[] pdfBytes = assessmentReporter.createPdfReport(assessment, details, users, orgUnit, answers);
            return ResponseEntity.ok()
                    .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=assessment_" + id + ".pdf")
                    .contentType(MediaType.APPLICATION_PDF)
                    .body(pdfBytes);
        } catch (Exception e) {
            byte[] failBytes = ("Error creating PDF: " + e.getMessage()).getBytes(StandardCharsets.UTF_8);
            return ResponseEntity.internalServerError()
                    .contentType(MediaType.APPLICATION_PDF)
                    .body(failBytes);
        }
    }

    // Download Excel - proper XLSX with control details, answers, and comments
    @GetMapping("/{id}/excel")
    public ResponseEntity<byte[]> downloadExcel(@PathVariable Long id) throws IOException {
        if (!authorizationService.canAccessAssessment(id) || authorizationService.isAssessor()) {
            throw denied("srv.assessment.permDownloadData", "You do not have permission to download this assessment data.");
        }
        Optional<Assessment> assessmentOpt = assessmentRepository.findById(id);
        if (!assessmentOpt.isPresent()) {
            return ResponseEntity.notFound().build();
        }
        Assessment assessment = assessmentOpt.get();

        // Catalog controls sorted by domain then reference (uses frozen snapshot for closed assessments)
        List<SecurityControl> controls = new ArrayList<>(assessment.getEffectiveControls());
        controls.sort(Comparator
            .comparing((SecurityControl sc) -> sc.getSecurityControlDomain() != null ? sc.getSecurityControlDomain().getName() : "",
                Comparator.nullsLast(String::compareTo))
            .thenComparing(sc -> sc.getReference() != null ? sc.getReference() : "",
                Comparator.nullsLast(String::compareTo)));

        // Local answers map: controlId â†’ AssessmentControlAnswer
        Optional<AssessmentDetails> detailsOpt = assessmentDetailsService.findByAssessmentId(id);
        Map<Long, AssessmentControlAnswer> localAnswers = new HashMap<>();
        if (detailsOpt.isPresent() && detailsOpt.get().getControlAnswers() != null) {
            for (AssessmentControlAnswer aca : detailsOpt.get().getControlAnswers()) {
                if (aca.getSecurityControl() != null) {
                    localAnswers.put(aca.getSecurityControl().getId(), aca);
                }
            }
        }

        // Inherited answers from org services (same logic as assessment view)
        Map<Long, OrgServiceInheritance> inherited = collectOrgServiceInheritance(assessment);

        try (XSSFWorkbook wb = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {

            // ---- Styles ----
            CellStyle headerStyle = wb.createCellStyle();
            Font headerFont = wb.createFont();
            headerFont.setBold(true);
            headerFont.setColor(IndexedColors.WHITE.getIndex());
            headerStyle.setFont(headerFont);
            headerStyle.setFillForegroundColor(IndexedColors.CORNFLOWER_BLUE.getIndex());
            headerStyle.setFillPattern(FillPatternType.SOLID_FOREGROUND);
            headerStyle.setBorderBottom(BorderStyle.THIN);

            CellStyle metaLabelStyle = wb.createCellStyle();
            Font metaLabelFont = wb.createFont();
            metaLabelFont.setBold(true);
            metaLabelStyle.setFont(metaLabelFont);

            CellStyle wrapStyle = wb.createCellStyle();
            wrapStyle.setWrapText(true);
            wrapStyle.setVerticalAlignment(VerticalAlignment.TOP);

            Sheet sheet = wb.createSheet(reportMsg.getOrDefault("report.excel.sheetName", "Assessment"));

            // ---- Meta info rows ----
            int rowIdx = 0;
            DateTimeFormatter excelDateFmt = DateTimeFormatter.ofPattern(
                    reportMsg.getOrDefault("report.excel.datePattern", "yyyy-MM-dd"));
            String[][] metaRows = {
                { reportMsg.getOrDefault("report.excel.meta.assessment", "Assessment"),   assessment.getName() != null ? assessment.getName() : "" },
                { reportMsg.getOrDefault("report.excel.meta.orgUnit", "Org Unit"),     assessment.getOrgUnit() != null ? assessment.getOrgUnit().getName() : "-" },
                { reportMsg.getOrDefault("report.excel.meta.catalog", "Catalog"),      assessment.getSecurityCatalog() != null ? assessment.getSecurityCatalog().getName() : "-" },
                { reportMsg.getOrDefault("report.excel.meta.status", "Status"),       assessment.getStatus() != null
                        ? reportMsg.getOrDefault("report.status." + assessment.getStatus().name(), assessment.getStatus().toString()) : "-" },
                { reportMsg.getOrDefault("report.excel.meta.creationDate", "Creation Date"), assessment.getCreationDate() != null ? assessment.getCreationDate().format(excelDateFmt) : "-" },
                { reportMsg.getOrDefault("report.excel.meta.exportDate", "Export Date"),   LocalDate.now().format(excelDateFmt) }
            };
            for (String[] meta : metaRows) {
                Row r = sheet.createRow(rowIdx++);
                Cell c0 = r.createCell(0);
                c0.setCellValue(meta[0]);
                c0.setCellStyle(metaLabelStyle);
                r.createCell(1).setCellValue(meta[1]);
            }
            rowIdx++; // blank separator

            // ---- Header row ----
            String[] headers = new String[AssessmentExcelLabels.COLUMNS.length];
            for (int i = 0; i < headers.length; i++) {
                headers[i] = reportMsg.getOrDefault(AssessmentExcelLabels.COLUMNS[i][0], AssessmentExcelLabels.COLUMNS[i][1]);
            }
            Row headerRow = sheet.createRow(rowIdx++);
            for (int i = 0; i < headers.length; i++) {
                Cell cell = headerRow.createCell(i);
                cell.setCellValue(headers[i]);
                cell.setCellStyle(headerStyle);
            }

            // ---- Data rows ----
            for (SecurityControl sc : controls) {
                Long ctrlId = sc.getId();
                String answerText = "";
                int score = 0;
                String source = reportMsg.getOrDefault("report.excel.source.notAnswered", "Not answered");
                String comment = "";

                boolean hasOverride = localAnswers.containsKey(ctrlId)
                    && Boolean.TRUE.equals(localAnswers.get(ctrlId).getIsOverride());
                boolean isNotApplicable = localAnswers.containsKey(ctrlId)
                    && Boolean.TRUE.equals(localAnswers.get(ctrlId).getIsNotApplicable());

                if (isNotApplicable) {
                    source = reportMsg.getOrDefault("report.excel.source.notApplicable", "Not Applicable");
                    AssessmentControlAnswer aca = localAnswers.get(ctrlId);
                    if (aca != null && aca.getComment() != null) {
                        comment = aca.getComment();
                    }
                } else

                if (hasOverride) {
                    AssessmentControlAnswer aca = localAnswers.get(ctrlId);
                    if (aca.getMaturityAnswer() != null) {
                        answerText = aca.getMaturityAnswer().getAnswer() != null ? aca.getMaturityAnswer().getAnswer() : "";
                        score = aca.getMaturityAnswer().getRating();
                    }
                    String orgSvcName = inherited.containsKey(ctrlId) ? inherited.get(ctrlId).orgServiceName : null;
                    source = orgSvcName != null
                            ? reportMsg.getOrDefault("report.excel.source.overrideOf", "Override (overriding: {0})", orgSvcName)
                            : reportMsg.getOrDefault(AssessmentExcelLabels.SOURCE_OVERRIDE_KEY, AssessmentExcelLabels.SOURCE_OVERRIDE);
                    if (aca.getComment() != null) comment = aca.getComment();

                } else if (inherited.containsKey(ctrlId)) {
                    OrgServiceInheritance inh = inherited.get(ctrlId);
                    if (inh.answer != null) {
                        answerText = inh.answer.getAnswer() != null ? inh.answer.getAnswer() : "";
                        score = inh.percent;
                    }
                    source = reportMsg.getOrDefault(AssessmentExcelLabels.SOURCE_INHERITED_KEY, AssessmentExcelLabels.SOURCE_INHERITED,
                            inh.orgServiceName != null ? inh.orgServiceName
                                    : reportMsg.getOrDefault("report.excel.orgServiceFallback", "Org Service"));
                    // Prefer local comment, fall back to org service comment
                    AssessmentControlAnswer local = localAnswers.get(ctrlId);
                    if (local != null && local.getComment() != null && !local.getComment().isEmpty()) {
                        comment = local.getComment();
                    } else if (inh.comment != null) {
                        comment = inh.comment;
                    }

                } else if (localAnswers.containsKey(ctrlId)) {
                    AssessmentControlAnswer aca = localAnswers.get(ctrlId);
                    if (aca.getMaturityAnswer() != null) {
                        answerText = aca.getMaturityAnswer().getAnswer() != null ? aca.getMaturityAnswer().getAnswer() : "";
                        score = aca.getMaturityAnswer().getRating();
                    }
                    source = reportMsg.getOrDefault("report.excel.source.direct", "Direct");
                    if (aca.getComment() != null) comment = aca.getComment();
                }

                Row row = sheet.createRow(rowIdx++);
                row.createCell(0).setCellValue(sc.getSecurityControlDomain() != null ? sc.getSecurityControlDomain().getName() : "");
                row.createCell(1).setCellValue(sc.getReference() != null ? sc.getReference() : "");
                row.createCell(2).setCellValue(sc.getName() != null ? sc.getName() : "");
                Cell descCell = row.createCell(3);
                descCell.setCellValue(sc.getDetail() != null ? sc.getDetail() : "");
                if (sc.getDetail() != null && !sc.getDetail().isEmpty()) descCell.setCellStyle(wrapStyle);
                row.createCell(4).setCellValue(answerText);
                if (!answerText.isEmpty()) {
                    row.createCell(5).setCellValue(score);
                } else {
                    row.createCell(5).setCellValue("");
                }
                row.createCell(6).setCellValue(source);
                Cell commentCell = row.createCell(7);
                commentCell.setCellValue(comment);
                if (!comment.isEmpty()) commentCell.setCellStyle(wrapStyle);
            }

            // Column widths
            sheet.setColumnWidth(0, 6000);   // Domain
            sheet.setColumnWidth(1, 3500);   // Reference
            sheet.setColumnWidth(2, 12000);  // Control Name
            sheet.setColumnWidth(3, 14000);  // Description
            sheet.setColumnWidth(4, 6000);   // Answer
            sheet.setColumnWidth(5, 3000);   // Score
            sheet.setColumnWidth(6, 8000);   // Source
            sheet.setColumnWidth(7, 14000);  // Comment

            // Freeze panes above data rows
            int dataStartRow = metaRows.length + 2; // meta + blank separator + header
            sheet.createFreezePane(0, dataStartRow);

            wb.write(out);
            byte[] excelBytes = out.toByteArray();
            String filename = "assessment_" + id + ".xlsx";
            return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"" + filename + "\"")
                .contentType(MediaType.parseMediaType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"))
                .body(excelBytes);
        }
    }

    // --- Create direct URL for assessment ---
    @PostMapping("/{id}/create-url")
    @ResponseBody
    public Map<String, String> createUrl(@PathVariable Long id) {
        if (!authorizationService.canAccessAssessmentUrls()) {
            throw denied("srv.assessment.permCreateUrls", "You do not have permission to create assessment URLs.");
        }
        AssessmentUrls url = assessmentUrlsService.createOrReplaceUrl(id);
        String fullUrl = "/assessment-direct/" + url.getUrl();
        Assessment updated = assessmentRepository.findById(id).orElse(null);
        String expiry = "";
        if (updated != null && updated.getUrlExpirationDate() != null) {
            expiry = updated.getUrlExpirationDate().format(java.time.format.DateTimeFormatter.ofPattern("dd MMM yyyy"));
        }
        Map<String, String> result = new java.util.HashMap<>();
        result.put("directUrl", fullUrl);
        result.put("expirationDate", expiry);
        return result;
    }

    // --- Set OrgUnit for Assessment ---
    @PostMapping("/{id}/set-orgunit")
    public String setOrgUnitForAssessment(@PathVariable Long id,
            @RequestParam(value = "orgUnitId", required = false) Long orgUnitId) {
        if (!authorizationService.isInformationSecurityManager()) {
            throw denied("srv.assessment.permSetOrgUnit", "You do not have permission to set an organization unit for this assessment.");
        }
        Optional<Assessment> assessmentOpt = assessmentRepository.findById(id);
        if (assessmentOpt.isPresent() && orgUnitId != null) {
            OrgUnit orgUnit = orgUnitService.getOrgUnit(orgUnitId).orElse(null);
            if (orgUnit != null) {
                Assessment assessment = assessmentOpt.get();
                assessment.setOrgUnit(orgUnit);
                assessmentRepository.save(assessment);
            }
        }
        return "redirect:/assessment/" + id;
    }

    // --- Assign Users to Assessment via API ---
    @PutMapping("/{id}/users")
    @ResponseBody
    public List<User> updateAssessmentUsers(@PathVariable Long id, @RequestBody List<Long> userIds) {
        if (!authorizationService.canModifyAssessment(id)) {
            throw denied("srv.assessment.permUpdateUsers", "You do not have permission to update assessment users.");
        }
        Optional<Assessment> opt = assessmentRepository.findById(id);
        if (opt.isEmpty())
            throw new org.springframework.web.server.ResponseStatusException(
                    org.springframework.http.HttpStatus.NOT_FOUND);
        Assessment assessment = opt.get();
        Set<User> users = userIds.stream()
                .map(uid -> userRepository.findById(uid).orElse(null))
                .filter(Objects::nonNull)
                .collect(Collectors.toSet());
        assessment.setUsers(users);
        assessment = assessmentRepository.save(assessment);
        return new ArrayList<>(users);
    }

    // --- Assign Interviewees to Assessment via API ---
    @PutMapping("/{id}/interviewees")
    @ResponseBody
    public List<Map<String, Object>> updateAssessmentInterviewees(@PathVariable Long id, @RequestBody List<Long> userIds) {
        if (!authorizationService.canModifyAssessment(id)) {
            throw denied("srv.assessment.permUpdateInterviewees", "You do not have permission to update assessment interviewees.");
        }
        Optional<Assessment> opt = assessmentRepository.findById(id);
        if (opt.isEmpty())
            throw new org.springframework.web.server.ResponseStatusException(
                    org.springframework.http.HttpStatus.NOT_FOUND);
        Assessment assessment = opt.get();
        Set<User> interviewees = userIds.stream()
                .map(uid -> userRepository.findById(uid).orElse(null))
                .filter(Objects::nonNull)
                .collect(Collectors.toSet());
        assessment.setInterviewees(interviewees);
        assessmentRepository.save(assessment);
        return interviewees.stream()
                .map(u -> { Map<String, Object> m = new java.util.LinkedHashMap<>(); m.put("id", u.getId()); m.put("name", u.getName()); return m; })
                .collect(Collectors.toList());
    }

    // Delegate workflow: fetch only assessor users for assignment modal
    @GetMapping("/{id}/assessors")
    @ResponseBody
    public List<User> getAssessorsForAssessment(@PathVariable Long id) {
        if (!authorizationService.canAccessAssessment(id)) {
            throw denied("srv.assessment.permAccess", "You do not have permission to access this assessment.");
        }

        Role role = authorizationService.getCurrentUserRole();
        boolean allowed = role == Role.ASSESSMENT_DELEGATE
                || role == Role.ADMIN
                || role == Role.INFORMATION_SECURITY_MANAGER;
        if (!allowed) {
            throw denied("srv.assessment.permViewAssessors", "You do not have permission to view assessors.");
        }

        return userRepository.findAll().stream()
                .filter(u -> u.getRole() == Role.ASSESSOR)
                .collect(Collectors.toList());
    }

    // Delegate workflow: add assessor users to an assessment without replacing existing users
    @PutMapping("/{id}/assessors")
    @ResponseBody
    public List<User> addAssessmentAssessors(@PathVariable Long id, @RequestBody List<Long> assessorUserIds) {
        if (!authorizationService.canAccessAssessment(id)) {
            throw denied("srv.assessment.permAccess", "You do not have permission to access this assessment.");
        }

        Role role = authorizationService.getCurrentUserRole();
        boolean delegateOrAdmin = role == Role.ASSESSMENT_DELEGATE
                || role == Role.ADMIN
                || role == Role.INFORMATION_SECURITY_MANAGER;
        if (!delegateOrAdmin) {
            throw denied("srv.assessment.permAddAssessors", "You do not have permission to add assessors to this assessment.");
        }

        Optional<Assessment> opt = assessmentRepository.findById(id);
        if (opt.isEmpty()) {
            throw new org.springframework.web.server.ResponseStatusException(
                    org.springframework.http.HttpStatus.NOT_FOUND);
        }

        Assessment assessment = opt.get();
        Set<User> updatedUsers = assessment.getUsers() == null
                ? new LinkedHashSet<>()
                : new LinkedHashSet<>(assessment.getUsers());

        for (Long userId : assessorUserIds) {
            User assessor = userRepository.findById(userId).orElse(null);
            if (assessor == null || assessor.getRole() != Role.ASSESSOR) {
                throw new org.springframework.web.server.ResponseStatusException(
                        org.springframework.http.HttpStatus.BAD_REQUEST,
                        msg.getOrDefault("srv.assessment.assessorRoleOnly", "Only users with the Assessor role can be added."));
            }
            updatedUsers.add(assessor);
        }

        assessment.setUsers(updatedUsers);
        assessment = assessmentRepository.save(assessment);
        return new ArrayList<>(assessment.getUsers());
    }

    // Save answer with override flag for org service answers
    @PostMapping("/{id}/answer-override")
    @ResponseBody
    public String saveAnswerWithOverride(@PathVariable Long id, @RequestParam Long controlId, @RequestParam Long answerId) {
        // Authorization check
        if (!authorizationService.canAnswerAssessment(id)) {
            return "forbidden";
        }
        Optional<AssessmentDetails> detailsOpt = assessmentDetailsService.findByAssessmentId(id);
        AssessmentDetails details = null;
        if (!detailsOpt.isPresent()) {
            // Try to find the assessment:
            Optional<Assessment> assessmentOpt = assessmentRepository.findById(id);
            if (!assessmentOpt.isPresent())
                return "fail";
            details = new AssessmentDetails();
            // Link this details entity to the assessment
            Set<Assessment> assessmentSet = new HashSet<>();
            assessmentSet.add(assessmentOpt.get());
            details.setAssessments(assessmentSet);
            details.setDate(LocalDate.now());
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
        SecurityControl control = securityControlRepository.findById(controlId).orElse(null);
        MaturityAnswer maturityAnswer = maturityAnswerRepository.findById(answerId).orElse(null);
        if (control == null || maturityAnswer == null)
            return "fail";

        if (found == null) {
            found = new AssessmentControlAnswer(control, maturityAnswer);
            found.setIsOverride(true);
            found.setIsNotApplicable(false);
            found = assessmentControlAnswerRepository.save(found);
            answers.add(found);
        } else {
            if (Boolean.TRUE.equals(found.getIsNotApplicable())) {
                return "not_applicable";
            }
            found.setMaturityAnswer(maturityAnswer);
            found.setIsOverride(true);
            found.setIsNotApplicable(false);
            found = assessmentControlAnswerRepository.save(found);
        }
        assessmentDetailsService.save(details);
        return "ok";
    }

    // Remove override and revert to org service answer
    @PostMapping("/{id}/control/{controlId}/remove-override")
    @ResponseBody
    public String removeOverride(@PathVariable Long id, @PathVariable Long controlId) {
        // Authorization check
        if (!authorizationService.canAnswerAssessment(id)) {
            return "forbidden";
        }
        Optional<AssessmentDetails> detailsOpt = assessmentDetailsService.findByAssessmentId(id);
        if (!detailsOpt.isPresent()) {
            return "fail";
        }
        AssessmentDetails details = detailsOpt.get();
        Set<AssessmentControlAnswer> answers = details.getControlAnswers();
        // Find and remove the answer that is marked as override
        AssessmentControlAnswer toRemove = null;
        for (AssessmentControlAnswer aca : answers) {
            if (aca.getSecurityControl() != null && aca.getSecurityControl().getId().equals(controlId) && aca.getIsOverride()) {
                toRemove = aca;
                break;
            }
        }
        if (toRemove != null) {
            if (Boolean.TRUE.equals(toRemove.getIsNotApplicable())) {
                return "not_applicable";
            }
            answers.remove(toRemove);
            assessmentControlAnswerRepository.delete(toRemove);
            assessmentDetailsService.save(details);
            return "ok";
        }
        return "fail";
    }

    // Get control state for UI update without page reload
    @GetMapping("/{id}/control/{controlId}/state")
    @ResponseBody
    public Map<String, Object> getControlState(@PathVariable Long id, @PathVariable Long controlId) {
        // Authorization check
        if (!authorizationService.canAccessAssessment(id)) {
            return Map.of("error", "forbidden");
        }
        
        Optional<Assessment> assessmentOpt = assessmentRepository.findById(id);
        if (assessmentOpt.isEmpty()) {
            return Map.of("error", "not_found");
        }
        
        Assessment assessment = assessmentOpt.get();
        Map<String, Object> state = new HashMap<>();
        
        // Find org service answer for this control with a single pre-aggregated pass
        OrgServiceInheritance inherited = collectOrgServiceInheritance(assessment).get(controlId);
        
        state.put("controlId", controlId);
        if (inherited != null && inherited.orgServiceName != null) {
            state.put("orgServiceName", inherited.orgServiceName);
        }
        if (inherited != null && inherited.answer != null && inherited.answer.getId() != null) {
            state.put("orgServiceAnswerId", inherited.answer.getId());
        }
        if (inherited != null && inherited.comment != null) {
            state.put("orgServiceComment", inherited.comment);
        }

        Optional<AssessmentDetails> detailsOpt = assessmentDetailsService.findByAssessmentId(id);
        if (detailsOpt.isPresent() && detailsOpt.get().getControlAnswers() != null) {
            for (AssessmentControlAnswer a : detailsOpt.get().getControlAnswers()) {
                if (a.getSecurityControl() != null
                        && controlId.equals(a.getSecurityControl().getId())
                        && Boolean.TRUE.equals(a.getIsNotApplicable())) {
                    state.put("isNotApplicable", true);
                    break;
                }
            }
        }
        
        return state;
    }

    @PostMapping("/{id}/control/{controlId}/not-applicable")
    @ResponseBody
    public ResponseEntity<Map<String, Object>> setNotApplicable(
            @PathVariable Long id,
            @PathVariable Long controlId,
            @RequestBody Map<String, Object> body) {
        if (!authorizationService.canAccessAssessment(id)) {
            return ResponseEntity.status(403).body(Map.of("error", "forbidden"));
        }
        if (!isStrictInformationSecurityManager()) {
            return ResponseEntity.status(403).body(Map.of("error", "forbidden"));
        }

        Optional<Assessment> assessmentOpt = assessmentRepository.findById(id);
        if (assessmentOpt.isEmpty()) {
            return ResponseEntity.status(404).body(Map.of("error", "not_found"));
        }
        Assessment assessment = assessmentOpt.get();
        if (!assessment.isOpen()) {
            return ResponseEntity.status(423).body(Map.of("error", "locked"));
        }

        SecurityControl control = securityControlRepository.findById(controlId).orElse(null);
        if (control == null) {
            return ResponseEntity.badRequest().body(Map.of("error", "invalid_control"));
        }

        boolean notApplicable = Boolean.TRUE.equals(body.get("notApplicable"));

        Optional<AssessmentDetails> detailsOpt = assessmentDetailsService.findByAssessmentId(id);
        AssessmentDetails details;
        if (detailsOpt.isEmpty() || !isOwnedByAssessment(detailsOpt.get(), id)) {
            details = new AssessmentDetails();
            Set<Assessment> assessmentSet = new HashSet<>();
            assessmentSet.add(assessment);
            details.setAssessments(assessmentSet);
            details.setDate(LocalDate.now());
        } else {
            details = detailsOpt.get();
        }

        Set<AssessmentControlAnswer> answers = details.getControlAnswers();
        AssessmentControlAnswer found = null;
        for (AssessmentControlAnswer aca : answers) {
            if (aca.getSecurityControl() != null && controlId.equals(aca.getSecurityControl().getId())) {
                found = aca;
                break;
            }
        }

        if (found == null) {
            found = new AssessmentControlAnswer(control, null);
            answers.add(found);
        }

        found.setIsNotApplicable(notApplicable);
        if (notApplicable) {
            found.setMaturityAnswer(null);
            found.setIsOverride(false);
        }
        assessmentControlAnswerRepository.save(found);
        assessmentDetailsService.save(details);
        assessmentSseService.broadcast(id, "update", buildUpdatePayload(id));

        return ResponseEntity.ok(Map.of("ok", true, "notApplicable", notApplicable));
    }

    // Generate AI management summary for an assessment
    @PostMapping("/{id}/management-summary")
    @ResponseBody
    public Map<String, Object> generateManagementSummary(@PathVariable Long id) {
        if (!authorizationService.canModifyAssessment(id)) {
            return Map.of("error", "forbidden");
        }
        Optional<Assessment> assessmentOpt = assessmentRepository.findById(id);
        if (assessmentOpt.isEmpty()) {
            return Map.of("error", "not_found");
        }
        Assessment assessment = assessmentOpt.get();
        Optional<AssessmentDetails> detailsOpt = assessmentDetailsService.findByAssessmentId(id);
        AssessmentDetails details = detailsOpt.orElse(null);

        // Build a comprehensive prompt for the AI
        StringBuilder prompt = new StringBuilder();
        prompt.append("You are a security expert. Generate a concise management summary for the following security assessment.\n\n");
        prompt.append("Assessment Name: ").append(assessment.getName()).append("\n");
        if (assessment.getOrgUnit() != null) {
            prompt.append("Organizational Unit: ").append(assessment.getOrgUnit().getName()).append("\n");
        }
        if (assessment.getSecurityCatalog() != null) {
            prompt.append("Security Catalog: ").append(assessment.getSecurityCatalog().getName()).append("\n");
        }
        prompt.append("Status: ").append(assessment.getStatus()).append("\n");
        prompt.append("Creation Date: ").append(assessment.getCreationDate()).append("\n");

        if (details != null && details.getControlAnswers() != null && !details.getControlAnswers().isEmpty()) {
            prompt.append("\nControl Answers Summary:\n");
            Map<String, Integer> answerCounts = new LinkedHashMap<>();
            int totalAnswered = 0;
            int totalControls = 0;
            double scoreSum = 0;
            int scoreCount = 0;
            for (AssessmentControlAnswer aca : details.getControlAnswers()) {
                if (Boolean.TRUE.equals(aca.getIsNotApplicable())) {
                    continue;
                }
                totalControls++;
                if (aca.getMaturityAnswer() != null) {
                    totalAnswered++;
                    String ans = aca.getMaturityAnswer().getAnswer();
                    answerCounts.merge(ans, 1, Integer::sum);
                    scoreSum += aca.getMaturityAnswer().getRating();
                    scoreCount++;
                    prompt.append("- ").append(aca.getSecurityControl() != null ? aca.getSecurityControl().getName() : "Unknown")
                          .append(": ").append(ans);
                    if (aca.getComment() != null && !aca.getComment().isBlank()) {
                        prompt.append(" (Comment: ").append(aca.getComment()).append(")");
                    }
                    prompt.append("\n");
                }
            }
            prompt.append("\nTotal controls: ").append(totalControls)
                  .append(", Answered: ").append(totalAnswered).append("\n");
            if (scoreCount > 0) {
                prompt.append("Average Maturity Score: ").append(String.format("%.1f", scoreSum / scoreCount)).append("\n");
            }
            prompt.append("Answer distribution: ").append(answerCounts).append("\n");
        }

        if (assessment.getComplianceCheck() != null) {
            prompt.append("\nCompliance Check: ").append(assessment.getComplianceCheck().getName()).append("\n");
        }

        Set<AssessmentStereotype> stereotypes = assessment.getStereotypes();
        if (stereotypes != null && !stereotypes.isEmpty()) {
            prompt.append("\nAssessment Stereotypes:\n");
            for (AssessmentStereotype st : stereotypes) {
                prompt.append("- ").append(st.getName());
                if (st.getDescription() != null && !st.getDescription().isBlank()) {
                    prompt.append(": ").append(st.getDescription());
                }
                prompt.append("\n");
            }
        }

        prompt.append("\nPlease provide a management summary covering: overall security posture, key findings, risks, and recommendations.");
        if (stereotypes != null && !stereotypes.isEmpty()) {
            prompt.append(" Additionally, include a dedicated paragraph for each assigned stereotype, discussing how the assessment findings relate to that stereotype's specific context and risk profile.");
        }
        prompt.append(" Return the response as HTML using only <p>, <strong>, <ul>, <li> tags. No markdown, no headers, no other HTML tags.");

        try {
            String summary = com.govinc.util.HtmlSanitizer.sanitizeSummary(OpenAIUtil.requireUsable(openAIUtil.askAI(prompt.toString(), false)));
            assessment.setManagementSummary(summary);
            assessmentRepository.save(assessment);
            return Map.of("summary", summary);
        } catch (OpenAIUtil.AiUnavailableException e) {
            throw e;
        } catch (Exception e) {
            return Map.of("error", msg.getOrDefault("srv.assessment.aiGenerationFailed", "AI generation failed: {0}", String.valueOf(e.getMessage())));
        }
    }

    // Lightweight poll endpoint: keeps session alive, registers presence, returns change token + active users
    // ---- SSE live-update subscription ----

    @GetMapping(value = "/{id}/events", produces = org.springframework.http.MediaType.TEXT_EVENT_STREAM_VALUE)
    @ResponseBody
    public SseEmitter subscribeEvents(@PathVariable Long id,
                                      jakarta.servlet.http.HttpSession session,
                                      jakarta.servlet.http.HttpServletRequest request) {
        // Tomcat re-dispatches a broken async (SSE) request back to its
        // original handler with DispatcherType.ERROR. In that mode the
        // response is no longer async-capable, and returning a fresh
        // SseEmitter would blow up inside ResponseBodyEmitterReturnValueHandler
        // with "Cannot start async: [ERROR]". Detect that here and return a
        // pre-completed emitter so the framework just closes the response
        // cleanly.
        if (request != null
                && request.getDispatcherType() != jakarta.servlet.DispatcherType.REQUEST
                && request.getDispatcherType() != jakarta.servlet.DispatcherType.ASYNC) {
            SseEmitter done = new SseEmitter(0L);
            try { done.complete(); } catch (Exception ignored) {}
            return done;
        }
        // Lazy associations are read in a transaction so no connection stays pinned to the long-lived SSE request.
        if (!Boolean.TRUE.equals(readOnlyTx().execute(s -> authorizationService.canAccessAssessment(id)))) {
            throw new UnauthorizedException(msg.getOrDefault("srv.assessment.permAccess", "You do not have permission to access this assessment."));
        }
        String displayName = "Unknown";
        try {
            User cu = authorizationService.getCurrentUser();
            if (cu != null && cu.getName() != null) displayName = cu.getName();
        } catch (Exception ignored) {}

        final Long assessmentId = id;
        // Use a per-connection UUID so multiple tabs in the same browser each get a distinct presence entry
        final String connectionKey = java.util.UUID.randomUUID().toString();
        assessmentPresenceService.register(assessmentId, connectionKey, displayName);

        SseEmitter emitter = assessmentSseService.subscribe(assessmentId, () -> {
            assessmentPresenceService.remove(assessmentId, connectionKey);
            assessmentSseService.broadcast(assessmentId, "presence",
                    assessmentPresenceService.getAllUsers(assessmentId));
        });

        // Send current state only to the newly connected client
        try {
            emitter.send(SseEmitter.event().name("update")
                    .data(buildUpdatePayload(assessmentId), org.springframework.http.MediaType.APPLICATION_JSON));
        } catch (Exception ex) {
            try { emitter.complete(); } catch (Exception ignored) {}
        }

        // Broadcast updated presence list to ALL connected clients (including the new one)
        assessmentSseService.broadcast(assessmentId, "presence",
                assessmentPresenceService.getAllUsers(assessmentId));
        return emitter;
    }

    /**
     * Sanity check: confirm the loaded AssessmentDetails really belongs to the assessment
     * id passed in the request URL. Historical data may contain AssessmentDetails rows that
     * were cross-linked (or whose assessment-link set was wiped) due to an earlier bug in
     * {@code AssessmentDetailsService.findById}, which silently treated an Assessment id as
     * an AssessmentDetails id when the two happened to collide. Without this check,
     * answering or commenting a control on assessment A could still mutate the leftover
     * details of assessment B.
     */
    private boolean isOwnedByAssessment(AssessmentDetails details, Long assessmentId) {
        if (details == null || assessmentId == null) return false;
        Set<Assessment> linked = details.getAssessments();
        if (linked == null || linked.isEmpty()) return false;
        for (Assessment a : linked) {
            if (a != null && assessmentId.equals(a.getId())) return true;
        }
        return false;
    }

    @Autowired
    private org.springframework.transaction.PlatformTransactionManager transactionManager;

    /**
     * Builds the controlAnswers + comments payload used by SSE update events and the ping endpoint.
     * Lazy associations are read inside a transaction so the JDBC connection is released on commit
     * instead of being pinned to the request's EntityManager.
     */
    private Map<String, Object> buildUpdatePayload(Long assessmentId) {
        return readOnlyTx().execute(status -> buildUpdatePayloadInTx(assessmentId));
    }

    private org.springframework.transaction.support.TransactionTemplate readOnlyTx() {
        org.springframework.transaction.support.TransactionTemplate tx =
                new org.springframework.transaction.support.TransactionTemplate(transactionManager);
        tx.setReadOnly(true);
        return tx;
    }

    private Map<String, Object> buildUpdatePayloadInTx(Long assessmentId) {
        Map<String, Long> controlAnswersMap = new java.util.LinkedHashMap<>();
        Map<String, String> commentsMap = new java.util.LinkedHashMap<>();
        Map<String, Boolean> notApplicableMap = new java.util.LinkedHashMap<>();
        Optional<AssessmentDetails> detailsOpt = assessmentDetailsService.findByAssessmentId(assessmentId);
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

    @GetMapping("/{id}/ping")
    @ResponseBody
    public Map<String, Object> pingAssessment(@PathVariable Long id,
            jakarta.servlet.http.HttpSession session) {
        Optional<Assessment> assessmentOpt = assessmentRepository.findById(id);
        if (assessmentOpt.isEmpty()) {
            return Map.of("error", "not_found");
        }
        Assessment assessment = assessmentOpt.get();
        // Register presence
        String displayName = "Unknown";
        try {
            User cu = authorizationService.getCurrentUser();
            if (cu != null && cu.getName() != null) displayName = cu.getName();
        } catch (Exception ignored) {}
        assessmentPresenceService.register(id, session.getId(), displayName);
        // Build fingerprint + collect inline-update payload
        Optional<AssessmentDetails> detailsOpt = assessmentDetailsService.findByAssessmentId(id);
        long answerCount = 0;
        long maxAnswerId = 0;
        long maturitySum = 0;
        Map<String, Long> controlAnswersMap = new java.util.LinkedHashMap<>();
        Map<String, String> commentsMap = new java.util.LinkedHashMap<>();
        Map<String, Boolean> notApplicableMap = new java.util.LinkedHashMap<>();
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
        java.util.List<String> others = assessmentPresenceService.getOtherUsers(id, session.getId());
        Map<String, Object> result = new java.util.LinkedHashMap<>();
        result.put("token", token);
        result.put("status", assessment.getStatus().toString());
        result.put("activeUsers", others);
        result.put("controlAnswers", controlAnswersMap);
        result.put("comments", commentsMap);
        result.put("notApplicable", notApplicableMap);
        return result;
    }

    // Toggle guide visibility in assessment-direct view
    @PostMapping("/{id}/guide-visible")
    @ResponseBody
    public Map<String, Object> setGuideVisible(@PathVariable Long id, @RequestBody Map<String, Object> body) {
        Optional<Assessment> assessmentOpt = assessmentRepository.findById(id);
        if (assessmentOpt.isEmpty()) {
            return Map.of("error", "not_found");
        }
        Assessment assessment = assessmentOpt.get();
        boolean visible = Boolean.TRUE.equals(body.get("guideVisibleInDirect"));
        assessment.setGuideVisibleInDirect(visible);
        assessmentRepository.save(assessment);
        return Map.of("guideVisibleInDirect", assessment.isGuideVisibleInDirect());
    }
}
