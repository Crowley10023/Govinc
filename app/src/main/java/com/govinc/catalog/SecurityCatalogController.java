package com.govinc.catalog;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;

import com.govinc.maturity.MaturityModel;
import com.govinc.maturity.MaturityModelRepository;

import jakarta.servlet.http.HttpServletResponse;

import java.util.*;
import java.util.stream.Collectors;
import org.springframework.http.HttpStatus;

@Controller
@RequestMapping("/security-catalog")
public class SecurityCatalogController {
    @Autowired
    private SecurityCatalogService service;

    @Autowired
    private SecurityControlService securityControlService;

    @Autowired
    private SecurityControlDomainService securityControlDomainService;

    @Autowired
    private MaturityModelRepository maturityModelRepository;

    @Autowired
    private com.govinc.i18n.Messages msg;

    // Helper: All security controls by domain, also handles unassigned controls
    private List<SecurityControlDomain> getAllDomainsWithAllControlsGrouped() {
        List<SecurityControlDomain> domains = securityControlDomainService.findAll();
        List<SecurityControl> allControls = securityControlService.findAll();
        Map<Long, SecurityControlDomain> domainMap = domains.stream().collect(Collectors.toMap(SecurityControlDomain::getId, d -> d));

        // Track assigned controls
        Set<Long> assignedControlIds = new HashSet<>();
        for (SecurityControlDomain domain : domains) {
            Set<SecurityControl> controlsForDomain = new HashSet<>();
            for (SecurityControl control : domain.getSecurityControls()) {
                controlsForDomain.add(control);
                assignedControlIds.add(control.getId());
            }
            domain.setSecurityControls(controlsForDomain);
        }

        // Add a synthetic domain for unassigned controls if necessary
        List<SecurityControl> unassignedControls = allControls.stream()
                .filter(ctrl -> ctrl.getSecurityControlDomain() == null || !domainMap.containsKey(ctrl.getSecurityControlDomain().getId()))
                .collect(Collectors.toList());

        if (!unassignedControls.isEmpty()) {
            SecurityControlDomain unassigned = new SecurityControlDomain();
            unassigned.setName(msg.getOrDefault("srv.catalog.catalog.unassignedDomain", "Unassigned"));
            unassigned.setDescription(msg.getOrDefault("srv.catalog.catalog.unassignedDomainDesc", "Security controls that are not assigned to any domain."));
            unassigned.setSecurityControls(new HashSet<>(unassignedControls));
            domains = new ArrayList<>(domains); // ensure it's mutable
            domains.add(unassigned);
        }
        return domains;
    }

    @GetMapping("/list")
    public String listSecurityCatalogs(Model model) {
        model.addAttribute("catalogs", service.findAll());
        return "security-catalogs";
    }

    @GetMapping("/edit")
    public String editSecurityCatalog(@RequestParam(required = false) Long id, Model model) {
        SecurityCatalog catalog = id != null ? service.findById(id).orElse(new SecurityCatalog()) : new SecurityCatalog();
        model.addAttribute("securityCatalog", catalog);
        addFormModel(model);
        return "edit-security-catalog";
    }

    private void addFormModel(Model model) {
        model.addAttribute("securityControlDomains", getAllDomainsWithAllControlsGrouped());
        model.addAttribute("maturityModels", maturityModelRepository.findAll());
        model.addAttribute("defaultAiSummaryPrompt", AiSummaryPrompts.DEFAULT);
        model.addAttribute("aiSummaryPromptMaxLength", AiSummaryPrompts.MAX_LENGTH);
    }

    @PostMapping("/edit")
    public String saveSecurityCatalog(
            @ModelAttribute SecurityCatalog catalog,
            @RequestParam Long maturityModelId,
            @RequestParam(value = "securityControls", required = false) List<Long> securityControlIds,
            @RequestParam(value = "sourceLanguage", required = false) String sourceLanguage,
            Model model,
            HttpServletResponse response) {
        MaturityModel maturityModel = maturityModelRepository.findById(maturityModelId).orElse(null);
        catalog.setMaturityModel(maturityModel);

        // Convert received IDs to Set<SecurityControl>
        Set<SecurityControl> selectedControls = new HashSet<>();
        if (securityControlIds != null) {
            selectedControls = securityControlService.findAll().stream()
                    .filter(control -> securityControlIds.contains(control.getId()))
                    .collect(Collectors.toSet());
        }
        catalog.setSecurityControls(selectedControls);

        String prompt = catalog.getAiSummaryPrompt();
        if (prompt != null && prompt.strip().length() > AiSummaryPrompts.MAX_LENGTH) {
            model.addAttribute("securityCatalog", catalog);
            model.addAttribute("aiSummaryPromptError", true);
            addFormModel(model);
            response.setStatus(HttpServletResponse.SC_BAD_REQUEST);
            return "edit-security-catalog";
        }

        SecurityCatalog saved = service.save(catalog);
        // CR-008 point 5: the manager confirms (or clears) the language of the catalog content; the field is optional in the form
        if (sourceLanguage != null && saved != null && saved.getId() != null) {
            service.setSourceLanguage(saved.getId(), sourceLanguage);
        }
        return "redirect:/security-catalog/list";
    }

    @PostMapping("/delete")
    @ResponseBody
    public ResponseEntity<Map<String, Object>> deleteSecurityCatalog(
            @RequestParam Long id,
            @RequestParam(value = "deleteControls", required = false) Boolean deleteControls) {
        try {
            SecurityCatalogDeletionResult result = service.deleteByIdWithResult(id, deleteControls != null && deleteControls);
            Map<String, Object> response = new HashMap<>();
            
            if (result.isSuccess()) {
                response.put("status", "success");
                response.put("message", result.getMessage());
                response.put("detailedMessage", result.getDetailedMessage());
                response.put("controlsDeleted", result.getControlsDeleted());
                response.put("controlsSkipped", result.getControlsSkipped());
                response.put("warnings", result.getWarnings());
                return ResponseEntity.ok(response);
            } else {
                response.put("status", "error");
                response.put("message", result.getMessage());
                response.put("detailedMessage", result.getDetailedMessage());
                response.put("warnings", result.getWarnings());
                
                // Return 409 Conflict for constraint violations (assessments dependency)
                if (result.isConflict() ||
                    result.getMessage().toLowerCase().contains("assessment") ||
                    result.getMessage().toLowerCase().contains("referenced by")) {
                    return ResponseEntity.status(HttpStatus.CONFLICT).body(response);
                } else {
                    return ResponseEntity.badRequest().body(response);
                }
            }
        } catch (DataIntegrityViolationException e) {
            Map<String, Object> response = new HashMap<>();
            response.put("status", "error");
            String errorMessage = msg.getOrDefault("srv.catalog.catalog.constraintReferenced",
                    "Cannot delete security catalog due to database constraints. " +
                    "This catalog is still referenced by other entities (assessments, controls, etc.). " +
                    "Please remove or reassign these references first.");
            response.put("message", errorMessage);
            response.put("detailedMessage", msg.getOrDefault("srv.catalog.catalog.technicalDetails",
                    "{0} Technical details: {1}", errorMessage, e.getMessage()));
            response.put("technicalError", e.getClass().getSimpleName());
            return ResponseEntity.status(HttpStatus.CONFLICT).body(response);
        } catch (Exception e) {
            Map<String, Object> response = new HashMap<>();
            response.put("status", "error");
            response.put("message", msg.getOrDefault("srv.catalog.catalog.deleteFailed", "Failed to delete security catalog: {0}", e.getMessage()));
            response.put("technicalError", e.getClass().getSimpleName());
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body(response);
        }
    }

    @GetMapping("/create")
    public String createSecurityCatalog(Model model) {
        model.addAttribute("securityCatalog", new SecurityCatalog());
        addFormModel(model);
        return "edit-security-catalog";
    }

    @GetMapping("/api")
    @ResponseBody
    public ResponseEntity<List<SecurityCatalogDto>> getSecurityCatalogsApi() {
        try {
            System.out.println("API endpoint called: /security-catalog/api");
            List<SecurityCatalog> catalogs = service.findAll();
            System.out.println("Found " + catalogs.size() + " catalogs");
            
            List<SecurityCatalogDto> catalogDtos = catalogs.stream()
                .map(SecurityCatalogDto::fromEntity)
                .collect(Collectors.toList());
                
            System.out.println("Returning DTO list with " + catalogDtos.size() + " items");
            return ResponseEntity.ok(catalogDtos);
        } catch (Exception e) {
            System.err.println("Error in getSecurityCatalogsApi: " + e.getMessage());
            e.printStackTrace();
            return ResponseEntity.internalServerError().build();
        }
    }
    
    @GetMapping("/api/test")
    @ResponseBody
    public ResponseEntity<String> testApi() {
        return ResponseEntity.ok("API endpoint is working!");
    }
}
