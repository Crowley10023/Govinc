package com.govinc.catalog;

import com.govinc.authorization.AuthorizationService;
import com.govinc.authorization.UnauthorizedException;
import com.govinc.i18n.Messages;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;

import com.govinc.util.JsonResponseUtil;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Set;
import java.util.stream.Collectors;

@Controller
@RequestMapping("/security-capability")
public class SecurityCapabilityController {

    @Autowired
    private SecurityCapabilityService service;

    @Autowired
    private SecurityCatalogService catalogService;

    @Autowired
    private SecurityControlDomainService domainService;

    @Autowired
    private AuthorizationService authorizationService;

    @Autowired
    private Messages msg;

    @GetMapping("/list")
    public String list(Model model) {
        if (!authorizationService.canAccessSecurityFramework()) {
            throw new UnauthorizedException(msg.getOrDefault("srv.catalog.capability.permView", "You do not have permission to view security capabilities."));
        }
        model.addAttribute("capabilities", service.findAll());
        return "security-capabilities";
    }

    @GetMapping("/create")
    public String createForm(Model model) {
        if (!authorizationService.canAccessSecurityFramework()) {
            throw new UnauthorizedException(msg.getOrDefault("srv.catalog.capability.permCreate", "You do not have permission to create security capabilities."));
        }
        model.addAttribute("capability", new SecurityCapability());
        model.addAttribute("allCatalogs", catalogService.findAll());
        model.addAttribute("allDomains", domainService.findAll());
        return "edit-security-capability";
    }

    @GetMapping("/edit")
    public String editForm(@RequestParam(required = false) Long id, Model model) {
        if (!authorizationService.canAccessSecurityFramework()) {
            throw new UnauthorizedException(msg.getOrDefault("srv.catalog.capability.permEdit", "You do not have permission to edit security capabilities."));
        }
        SecurityCapability capability = id != null
                ? service.findById(id).orElse(new SecurityCapability())
                : new SecurityCapability();
        model.addAttribute("capability", capability);
        model.addAttribute("allCatalogs", catalogService.findAll());
        model.addAttribute("allDomains", domainService.findAll());
        return "edit-security-capability";
    }

    @PostMapping("/save")
    public String save(
            @ModelAttribute SecurityCapability capability,
            @RequestParam(value = "catalogId", required = false) Long catalogId,
            @RequestParam(value = "domainIds", required = false) List<Long> domainIds) {
        if (!authorizationService.canAccessSecurityFramework()) {
            throw new UnauthorizedException(msg.getOrDefault("srv.catalog.capability.permSave", "You do not have permission to save security capabilities."));
        }
        if (catalogId != null) {
            catalogService.findById(catalogId).ifPresent(capability::setSecurityCatalog);
        } else {
            capability.setSecurityCatalog(null);
        }
        Set<SecurityControlDomain> domains = new HashSet<>();
        if (domainIds != null) {
            domainIds.forEach(did -> domainService.findById(did).ifPresent(domains::add));
        }
        capability.setDomains(domains);
        service.save(capability);
        return "redirect:/security-capability/list";
    }

    // ─── Mapping ─────────────────────────────────────────────────────────────

    @GetMapping("/mapping")
    public String mappingPage(Model model) {
        if (!authorizationService.canAccessSecurityFramework()) {
            throw new UnauthorizedException(msg.getOrDefault("srv.catalog.capability.permMapping", "You do not have permission to manage capability mappings."));
        }
        List<SecurityControlDomain> allDomains = domainService.findAll();
        List<SecurityCatalog> allCatalogs = catalogService.findAll();
        List<SecurityCapability> allCapabilities = service.findAll();

        // domainCapabilities: domain ID → list of capabilities mapped to it
        Map<Long, List<SecurityCapability>> domainCapabilities = new HashMap<>();
        for (SecurityControlDomain domain : allDomains) {
            domainCapabilities.put(domain.getId(), new ArrayList<>());
        }
        for (SecurityCapability cap : allCapabilities) {
            for (SecurityControlDomain domain : cap.getDomains()) {
                List<SecurityCapability> list = domainCapabilities.get(domain.getId());
                if (list != null) list.add(cap);
            }
        }

        // domainCatalogIds: domain ID → comma-separated catalog IDs (for JS filter)
        Map<Long, String> domainCatalogIds = new HashMap<>();
        for (SecurityControlDomain domain : allDomains) {
            String catIds = domain.getSecurityControls().stream()
                    .flatMap(ctrl -> ctrl.getSecurityCatalogs().stream())
                    .map(c -> String.valueOf(c.getId()))
                    .distinct()
                    .collect(Collectors.joining(","));
            domainCatalogIds.put(domain.getId(), catIds);
        }

        model.addAttribute("allDomains", allDomains);
        model.addAttribute("allCatalogs", allCatalogs);
        model.addAttribute("allCapabilities", allCapabilities);
        model.addAttribute("domainCapabilities", domainCapabilities);
        model.addAttribute("domainCatalogIds", domainCatalogIds);
        return "security-capability-mapping";
    }

    @PostMapping("/mapping/add")
    @ResponseBody
    public String mappingAdd(@RequestParam Long capabilityId, @RequestParam Long domainId) {
        if (!authorizationService.canAccessSecurityFramework()) {
            return JsonResponseUtil.buildErrorResponse(msg.getOrDefault("srv.common.forbidden", "Forbidden"),
                    msg.getOrDefault("srv.catalog.capability.permMapping", "You do not have permission to manage capability mappings."));
        }
        try {
            SecurityControlDomain domain = domainService.findById(domainId)
                    .orElseThrow(() -> new NoSuchElementException(
                            msg.getOrDefault("srv.catalog.capability.domainNotFound", "Domain not found: {0}", String.valueOf(domainId))));
            service.addDomainToCapability(capabilityId, domain);
            return JsonResponseUtil.buildSuccessResponse(msg.getOrDefault("srv.catalog.capability.mappingAdded", "Mapping added successfully"));
        } catch (NoSuchElementException e) {
            return JsonResponseUtil.buildErrorResponse(msg.getOrDefault("srv.common.notFound", "Not Found"), e.getMessage());
        } catch (Exception e) {
            return JsonResponseUtil.buildErrorResponse(msg.getOrDefault("srv.common.error", "Error"),
                    msg.getOrDefault("srv.catalog.capability.mappingAddFailed", "Unable to add mapping."));
        }
    }

    @PostMapping("/mapping/remove")
    @ResponseBody
    public String mappingRemove(@RequestParam Long capabilityId, @RequestParam Long domainId) {
        if (!authorizationService.canAccessSecurityFramework()) {
            return JsonResponseUtil.buildErrorResponse(msg.getOrDefault("srv.common.forbidden", "Forbidden"),
                    msg.getOrDefault("srv.catalog.capability.permMapping", "You do not have permission to manage capability mappings."));
        }
        try {
            service.removeDomainFromCapability(capabilityId, domainId);
            return JsonResponseUtil.buildSuccessResponse(msg.getOrDefault("srv.catalog.capability.mappingRemoved", "Mapping removed successfully"));
        } catch (NoSuchElementException e) {
            return JsonResponseUtil.buildErrorResponse(msg.getOrDefault("srv.common.notFound", "Not Found"), e.getMessage());
        } catch (Exception e) {
            return JsonResponseUtil.buildErrorResponse(msg.getOrDefault("srv.common.error", "Error"),
                    msg.getOrDefault("srv.catalog.capability.mappingRemoveFailed", "Unable to remove mapping."));
        }
    }

    // ─── Delete ──────────────────────────────────────────────────────────────

    @PostMapping("/delete")
    @ResponseBody
    public String delete(@RequestParam(required = false) Long id) {
        if (!authorizationService.canAccessSecurityFramework()) {
            return JsonResponseUtil.buildErrorResponse(msg.getOrDefault("srv.common.forbidden", "Forbidden"),
                    msg.getOrDefault("srv.catalog.capability.permDelete", "You do not have permission to delete security capabilities."));
        }
        if (id == null) {
            return JsonResponseUtil.buildErrorResponse(msg.getOrDefault("srv.common.invalidId", "Invalid ID"),
                    msg.getOrDefault("srv.catalog.capability.invalidId", "The provided capability ID is invalid."));
        }
        try {
            service.deleteById(id);
            return JsonResponseUtil.buildSuccessResponse(msg.getOrDefault("srv.catalog.capability.deleted", "Capability deleted successfully"));
        } catch (DataIntegrityViolationException e) {
            return JsonResponseUtil.buildErrorResponse(msg.getOrDefault("srv.catalog.capability.cannotDeleteTitle", "Cannot Delete Capability"),
                    msg.getOrDefault("srv.catalog.capability.cannotDelete", "This capability cannot be deleted because it is referenced by a capability report."));
        } catch (Exception e) {
            return JsonResponseUtil.buildErrorResponse(msg.getOrDefault("srv.catalog.capability.deleteErrorTitle", "Deletion Error"),
                    msg.getOrDefault("srv.catalog.capability.deleteError", "An error occurred while deleting the capability."));
        }
    }
}
