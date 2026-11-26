package com.govinc.catalog;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;
import com.govinc.util.JsonResponseUtil;

@Controller
@RequestMapping("/security-control-domain")
public class SecurityControlDomainController {
    @Autowired
    private SecurityControlDomainService service;

    @Autowired
    private com.govinc.i18n.Messages msg;

    @GetMapping("/list")
    public String listDomains(Model model) {
        model.addAttribute("domains", service.findAll());
        return "security-control-domains";
    }

    @GetMapping("/edit")
    public String editDomain(@RequestParam(required = false) Long id, Model model) {
        SecurityControlDomain domain = id != null ? service.findById(id).orElse(new SecurityControlDomain()) : new SecurityControlDomain();
        model.addAttribute("domain", domain);
        return "edit-security-control-domain";
    }

    @PostMapping("/edit")
    public String saveDomain(@ModelAttribute SecurityControlDomain domain) {
        service.save(domain);
        return "redirect:/security-control-domain/list";
    }

    @PostMapping("/delete")
    @ResponseBody
    public String deleteDomain(@RequestParam(required = false) Long id) {
        if (id == null) {
            return JsonResponseUtil.buildErrorResponse(msg.getOrDefault("srv.common.invalidId", "Invalid ID"),
                    msg.getOrDefault("srv.catalog.domain.invalidId", "The provided domain ID is invalid."));
        }
        
        try {
            service.deleteById(id);
            return JsonResponseUtil.buildSuccessResponse(msg.getOrDefault("srv.catalog.domain.deleted", "Domain deleted successfully"));
        } catch (DataIntegrityViolationException e) {
            // Handle foreign key constraint violations
            return JsonResponseUtil.buildErrorResponse(
                msg.getOrDefault("srv.catalog.domain.cannotDeleteTitle", "Cannot Delete Domain"),
                msg.getOrDefault("srv.catalog.domain.cannotDelete", "This domain cannot be deleted because it is still in use. Please remove all associated security controls first.")
            );
        } catch (Exception e) {
            return JsonResponseUtil.buildErrorResponse(
                msg.getOrDefault("srv.catalog.domain.deleteErrorTitle", "Deletion Error"),
                msg.getOrDefault("srv.catalog.domain.deleteError", "An error occurred while deleting the domain. Please try again later.")
            );
        }
    }

    @GetMapping("/create")
    public String createDomain(Model model) {
        model.addAttribute("domain", new SecurityControlDomain());
        return "edit-security-control-domain";
    }
}
