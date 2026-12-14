package com.govinc.controller;

import com.govinc.entity.GeneralConfig;
import com.govinc.assessment.CiaService;
import com.govinc.assessment.ProtectionLevel;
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

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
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

    @Autowired
    private CiaService ciaService;

    @Autowired
    private com.govinc.translation.ContentLanguages contentLanguages;

    @Autowired
    private com.govinc.translation.TranslationJobService translationJobs;

    @GetMapping("/config/general")
    public String getConfigPage(Model model) {
        model.addAttribute("config", generalConfigService.getOrCreate());
        model.addAttribute("processFeatureEnabled", processFeature.isEnabled());
        model.addAttribute("processKillSwitch", processFeature.isKillSwitchOn());
        model.addAttribute("ciaLevels", ciaLevelRows());
        model.addAttribute("contentLanguageOptions", i18nService.languages().stream()
                .filter(language -> contentLanguages.available().contains(language.code())).toList());
        model.addAttribute("enabledContentLanguages", contentLanguages.enabled());
        return "general-config";
    }

    /** The four CIA levels with their label, the translated default text and the own text of this installation. */
    private List<Map<String, String>> ciaLevelRows() {
        GeneralConfig config = generalConfigService.getOrCreate();
        List<Map<String, String>> rows = new ArrayList<>();
        for (ProtectionLevel level : ProtectionLevel.values()) {
            Map<String, String> row = new LinkedHashMap<>();
            row.put("id", level.name());
            row.put("label", ciaService.label(level));
            row.put("defaultText", ciaService.defaultDescription(level));
            String custom = CiaService.customDescription(config, level);
            row.put("custom", custom == null ? "" : custom);
            rows.add(row);
        }
        return rows;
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

            // CR-008 point 3: own texts of the CIA levels; a blank text goes back to the translated default
            if (data.get("ciaDescriptions") instanceof Map<?, ?> descriptions) {
                for (ProtectionLevel level : ProtectionLevel.values()) {
                    if (descriptions.get(level.name()) instanceof String text) {
                        if (text.strip().length() > CiaService.MAX_DESCRIPTION) {
                            return ResponseEntity.badRequest().body(Map.of("error", messages.getOrDefault("srv.config.cia.tooLong",
                                    "A level description may have at most {0} characters.", String.valueOf(CiaService.MAX_DESCRIPTION))));
                        }
                        CiaService.setCustomDescription(config, level, text);
                    }
                }
            }

            // CR-008 point 5: content languages (subset of the UI languages) the catalog content is translated into automatically
            java.util.List<String> newlyEnabledLanguages = java.util.List.of();
            if (data.get("contentLanguages") instanceof List<?> codes) {
                String csv = contentLanguages.toCsv(codes);
                newlyEnabledLanguages = contentLanguages.added(config.getContentLanguages(), csv);
                config.setContentLanguages(csv);
            }

            generalConfigRepository.save(config);

            // Refresh in-memory cache so subsequent requests see new value
            generalConfigService.refresh();
            contentLanguages.refresh();
            // enabling a language translates the existing content in the background; new and changed content afterwards
            newlyEnabledLanguages.forEach(translationJobs::startForEnabledLanguageAsync);

            // Apply to current admin session immediately
            session.setMaxInactiveInterval(config.getSessionTimeoutMinutes() * 60);

            return ResponseEntity.ok(Map.of("success", true,
                    "sessionTimeoutMinutes", config.getSessionTimeoutMinutes(),
                    "assessmentUrlLifetimeDays", config.getAssessmentUrlLifetimeDays(),
                    "processKillSwitch", processFeature.isKillSwitchOn(),
                    "contentLanguages", new java.util.ArrayList<>(contentLanguages.enabled()),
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
