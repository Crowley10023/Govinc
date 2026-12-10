package com.govinc.controller;

import com.govinc.entity.GeneralConfig;
import com.govinc.i18n.I18nService;
import com.govinc.process.ProcessFeatureService;
import com.govinc.repository.GeneralConfigRepository;
import com.govinc.service.GeneralConfigService;
import jakarta.servlet.http.HttpSession;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;

import java.util.Locale;
import java.util.Map;

@Controller
public class GeneralConfigController {

    @Autowired
    private GeneralConfigService generalConfigService;

    @Autowired
    private GeneralConfigRepository generalConfigRepository;

    @Autowired
    private I18nService i18nService;

    @Autowired
    private ProcessFeatureService processFeature;

    @Autowired
    private com.govinc.i18n.Messages messages;

    @GetMapping("/config/general")
    public String getConfigPage(Model model) {
        model.addAttribute("config", generalConfigService.getOrCreate());
        model.addAttribute("processFeatureEnabled", processFeature.isEnabled());
        model.addAttribute("processKillSwitch", processFeature.isKillSwitchOn());
        return "general-config";
    }

    @GetMapping("/config/external-access")
    public String getExternalAccessPage(Model model) {
        model.addAttribute("config", generalConfigService.getOrCreate());
        return "external-access";
    }

    @PostMapping("/config/general")
    @ResponseBody
    public ResponseEntity<?> saveConfig(@RequestBody Map<String, Object> data, HttpSession session) {
        try {
            GeneralConfig config = generalConfigService.getOrCreate();

            Object timeout = data.get("sessionTimeoutMinutes");
            if (timeout instanceof Number n) {
                int minutes = Math.max(1, Math.min(1440, n.intValue()));
                config.setSessionTimeoutMinutes(minutes);
            }

            Object lifetime = data.get("assessmentUrlLifetimeDays");
            if (lifetime instanceof Number n) {
                config.setAssessmentUrlLifetimeDays(Math.max(1, Math.min(3650, n.intValue())));
            }

            // Blank resets to the first supported language; unsupported values are ignored
            Object defaultLanguage = data.get("defaultLanguage");
            if (defaultLanguage instanceof String code) {
                if (code.isBlank()) {
                    config.setDefaultLanguage(null);
                } else {
                    Locale supported = i18nService.findSupported(code);
                    if (supported != null) config.setDefaultLanguage(supported.toLanguageTag());
                }
            }

            if (processFeature.isEnabled() && data.get("processKillSwitch") instanceof Boolean on) {
                config.setProcessKillSwitch(on);
            }

            generalConfigRepository.save(config);

            // Refresh in-memory cache so subsequent requests see new value
            generalConfigService.refresh();

            // Apply to current admin session immediately
            session.setMaxInactiveInterval(config.getSessionTimeoutMinutes() * 60);

            return ResponseEntity.ok(Map.of("success", true,
                    "sessionTimeoutMinutes", config.getSessionTimeoutMinutes(),
                    "assessmentUrlLifetimeDays", config.getAssessmentUrlLifetimeDays(),
                    "processKillSwitch", processFeature.isKillSwitchOn(),
                    "defaultLanguage", i18nService.getDefaultLocale().toLanguageTag()));
        } catch (Exception e) {
            return ResponseEntity.badRequest().body(Map.of("error", e.getMessage()));
        }
    }

    @PostMapping("/config/external-access")
    @ResponseBody
    public ResponseEntity<?> saveExternalAccess(@RequestBody Map<String, Object> data) {
        try {
            GeneralConfig config = generalConfigService.getOrCreate();

            Object externalAccessUrl = data.get("externalAccessUrl");
            String normalized = externalAccessUrl == null ? "" : String.valueOf(externalAccessUrl).trim();
            if (!normalized.isEmpty() && !GeneralConfigService.isHttpUrl(normalized)) {
                return ResponseEntity.badRequest().body(Map.of("error", messages.getOrDefault(
                        "srv.config.externalAccess.invalidUrl", "The external access URL must be an absolute http:// or https:// URL.")));
            }
            config.setExternalAccessUrl(normalized.isEmpty() ? null : normalized);

            generalConfigRepository.save(config);

            // Refresh in-memory cache so subsequent requests see new value
            generalConfigService.refresh();

            return ResponseEntity.ok(Map.of("success", true,
                    "externalAccessUrl", generalConfigService.getExternalAccessUrl()));
        } catch (Exception e) {
            return ResponseEntity.badRequest().body(Map.of("error", e.getMessage()));
        }
    }
}
