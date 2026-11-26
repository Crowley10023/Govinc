package com.govinc.controller;

import com.govinc.entity.AIProvider;
import com.govinc.entity.OpenAIConfiguration;
import com.govinc.repository.OpenAIConfigurationRepository;
import com.govinc.repository.AIProviderRepository;
import com.govinc.entity.LayoutConfiguration;
import com.govinc.entity.LayoutConfigurationRepository;
import com.govinc.util.OpenAIUtil;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import java.util.List;
import java.util.Map;

@Controller
@RequestMapping("/config/openai")
public class OpenAIConfigController {
    private final OpenAIConfigurationRepository openAIConfigurationRepository;
    private final AIProviderRepository providerRepository;
    private final OpenAIUtil openAIUtil;
    private final LayoutConfigurationRepository layoutConfigurationRepository;

    @Autowired(required = false)
    private com.govinc.i18n.Messages messages;

    private String t(String key, String fallback, Object... args) {
        return messages != null ? messages.getOrDefault(key, fallback, args)
                : (args.length == 0 ? fallback : java.text.MessageFormat.format(fallback, args));
    }

    private static final java.util.regex.Pattern SECRET_SETTING =
            java.util.regex.Pattern.compile("key|secret|token|password", java.util.regex.Pattern.CASE_INSENSITIVE);

    private static boolean isSecretSetting(String key) {
        return key != null && SECRET_SETTING.matcher(key).find();
    }

    /**
     * Browser representation of a provider. Secret settings (api keys, tokens, ...) are never returned;
     * {@code secretSettingsSet} lists the secret setting names that have a stored value and {@code apiKeySet}
     * is the convenience flag for the "apiKey" setting.
     */
    private static Map<String, Object> toView(AIProvider provider) {
        Map<String, Object> view = new java.util.LinkedHashMap<>();
        view.put("id", provider.getId());
        view.put("name", provider.getName());
        view.put("displayName", provider.getDisplayName());
        view.put("active", provider.isActive());
        view.put("description", provider.getDescription());
        Map<String, String> visible = new java.util.LinkedHashMap<>();
        List<String> secretKeysSet = new java.util.ArrayList<>();
        for (Map.Entry<String, String> entry : provider.getSettings().entrySet()) {
            if (isSecretSetting(entry.getKey())) {
                if (entry.getValue() != null && !entry.getValue().isBlank()) {
                    secretKeysSet.add(entry.getKey());
                }
            } else {
                visible.put(entry.getKey(), entry.getValue());
            }
        }
        view.put("settings", visible);
        view.put("secretSettingsSet", secretKeysSet);
        view.put("apiKeySet", secretKeysSet.contains("apiKey"));
        return view;
    }

    @Autowired
    public OpenAIConfigController(
            OpenAIConfigurationRepository repo,
            AIProviderRepository providerRepository,
            LayoutConfigurationRepository layoutConfigRepo,
            OpenAIUtil openAIUtil) {
        this.openAIConfigurationRepository = repo;
        this.providerRepository = providerRepository;
        this.layoutConfigurationRepository = layoutConfigRepo;
        this.openAIUtil = openAIUtil;
    }

    @GetMapping
    public String getConfigPage(Model model, @RequestParam(required = false) String testResult) {
        // Get or create main configuration
        OpenAIConfiguration config = openAIConfigurationRepository.findAll().stream()
                .findFirst()
                .orElse(new OpenAIConfiguration());

        // Get all available providers
        List<AIProvider> allProviders = providerRepository.findAll();
        AIProvider activeProvider = config.getActiveProvider();

        // If no active provider is set, try to find one that's marked as active
        if (activeProvider == null) {
            activeProvider = providerRepository.findFirstByActiveTrue().orElse(null);
            if (activeProvider != null) {
                config.setActiveProvider(activeProvider);
                openAIConfigurationRepository.save(config);
            }
        }

        model.addAttribute("config", config);
        model.addAttribute("allProviders", allProviders);
        model.addAttribute("activeProvider", activeProvider);

        if (testResult != null) {
            model.addAttribute("testResult", testResult);
        }

        return "openai-config";
    }

    @PostMapping(produces = MediaType.APPLICATION_JSON_VALUE)
    @ResponseBody
    public ResponseEntity<?> saveConfig(@RequestBody java.util.Map<String, Object> configData) {
        try {
            // Load existing configuration or create new one
            OpenAIConfiguration config = openAIConfigurationRepository.findAll()
                    .stream()
                    .findFirst()
                    .orElse(new OpenAIConfiguration());

            // Set active provider
            Object activeProviderIdObj = configData.get("activeProviderId");
            if (activeProviderIdObj != null) {
                Long activeProviderId = null;
                if (activeProviderIdObj instanceof Number) {
                    activeProviderId = ((Number) activeProviderIdObj).longValue();
                } else if (activeProviderIdObj instanceof String && !((String) activeProviderIdObj).isEmpty()) {
                    try {
                        activeProviderId = Long.parseLong((String) activeProviderIdObj);
                    } catch (NumberFormatException e) {
                        // Ignore, activeProviderId stays null
                    }
                }
                
                if (activeProviderId != null && activeProviderId > 0) {
                    AIProvider provider = providerRepository.findById(activeProviderId).orElse(null);
                    config.setActiveProvider(provider);
                }
            }

            // Set summary prompt
            Object summaryPromptObj = configData.get("summaryPrompt");
            if (summaryPromptObj != null) {
                config.setSummaryPrompt(summaryPromptObj.toString());
            }

            openAIConfigurationRepository.save(config);
            return ResponseEntity.ok(java.util.Map.of("success", true, "message", t("srv.config.openai.saved", "Configuration saved")));
        } catch (Exception e) {
            return ResponseEntity.status(500).body(
                java.util.Map.of("success", false, "error", e.getMessage())
            );
        }
    }

    @PostMapping(path = "/provider/create", produces = MediaType.APPLICATION_JSON_VALUE)
    @ResponseBody
    public ResponseEntity<?> createProvider(@RequestBody AIProvider provider) {
        try {
            // Note: Display name uniqueness is enforced by database constraint
            // Provider name (type) can be duplicated to allow multiple instances of same provider type
            // (e.g., two different Ollama instances with different models)

            // Ensure only one active provider
            if (provider.isActive()) {
                List<AIProvider> allProviders = providerRepository.findAll();
                for (AIProvider p : allProviders) {
                    if (p.isActive()) {
                        p.setActive(false);
                        providerRepository.save(p);
                    }
                }
            }

            AIProvider saved = providerRepository.save(provider);
            return ResponseEntity.ok(java.util.Map.of("success", true, "provider", toView(saved)));
        } catch (org.springframework.dao.DataIntegrityViolationException e) {
            // Handle unique constraint violation on displayName
            if (e.getMessage() != null && e.getMessage().contains("displayName")) {
                return ResponseEntity.badRequest().body(
                    java.util.Map.of("success", false, "error", t("srv.config.openai.duplicateName", "A provider with this display name already exists. Please use a different name."))
                );
            }
            return ResponseEntity.status(500).body(
                java.util.Map.of("success", false, "error", t("srv.config.openai.databaseError", "Database error: {0}", e.getMessage()))
            );
        } catch (Exception e) {
            return ResponseEntity.status(500).body(
                java.util.Map.of("success", false, "error", e.getMessage())
            );
        }
    }

    @PutMapping(path = "/provider/{id}", produces = MediaType.APPLICATION_JSON_VALUE)
    @ResponseBody
    public ResponseEntity<?> updateProvider(@PathVariable Long id, @RequestBody AIProvider providerData) {
        try {
            AIProvider provider = providerRepository.findById(id)
                .orElseThrow(() -> new Exception(t("srv.config.openai.notFound", "Provider not found")));

            // Don't allow name change
            provider.setDisplayName(providerData.getDisplayName());
            provider.setDescription(providerData.getDescription());
            
            // MERGE settings instead of replacing them
            // This ensures that settings not explicitly updated are preserved
            if (providerData.getSettings() != null) {
                Map<String, String> currentSettings = provider.getSettings();
                for (java.util.Map.Entry<String, String> entry : providerData.getSettings().entrySet()) {
                    // A blank/absent secret means "keep the stored value" (the browser never receives secrets)
                    if (isSecretSetting(entry.getKey()) && (entry.getValue() == null || entry.getValue().isBlank())) {
                        continue;
                    }
                    currentSettings.put(entry.getKey(), entry.getValue());
                }
                // Note: If a setting was explicitly removed from the frontend, it should be sent with an empty value or removed from the new settings map
                // The current implementation will preserve settings that aren't in the update request
            }

            // If setting to active, deactivate others
            if (providerData.isActive() && !provider.isActive()) {
                List<AIProvider> allProviders = providerRepository.findAll();
                for (AIProvider p : allProviders) {
                    if (!p.getId().equals(id) && p.isActive()) {
                        p.setActive(false);
                        providerRepository.save(p);
                    }
                }
            }

            provider.setActive(providerData.isActive());
            AIProvider saved = providerRepository.save(provider);
            return ResponseEntity.ok(java.util.Map.of("success", true, "provider", toView(saved)));
        } catch (org.springframework.dao.DataIntegrityViolationException e) {
            // Handle unique constraint violation on displayName
            if (e.getMessage() != null && e.getMessage().contains("displayName")) {
                return ResponseEntity.badRequest().body(
                    java.util.Map.of("success", false, "error", t("srv.config.openai.duplicateName", "A provider with this display name already exists. Please use a different name."))
                );
            }
            return ResponseEntity.status(500).body(
                java.util.Map.of("success", false, "error", t("srv.config.openai.databaseError", "Database error: {0}", e.getMessage()))
            );
        } catch (Exception e) {
            return ResponseEntity.status(500).body(
                java.util.Map.of("success", false, "error", e.getMessage())
            );
        }
    }

    @PostMapping(path = "/provider/{id}/activate", produces = MediaType.APPLICATION_JSON_VALUE)
    @ResponseBody
    public ResponseEntity<?> activateProvider(@PathVariable Long id) {
        try {
            AIProvider provider = providerRepository.findById(id)
                .orElseThrow(() -> new Exception(t("srv.config.openai.notFound", "Provider not found")));

            // Deactivate all other providers
            List<AIProvider> allProviders = providerRepository.findAll();
            for (AIProvider p : allProviders) {
                if (!p.getId().equals(id) && p.isActive()) {
                    p.setActive(false);
                    providerRepository.save(p);
                }
            }

            // Activate this provider
            provider.setActive(true);
            AIProvider saved = providerRepository.save(provider);

            // Update main configuration to use this provider
            OpenAIConfiguration config = openAIConfigurationRepository.findAll()
                    .stream()
                    .findFirst()
                    .orElse(new OpenAIConfiguration());
            config.setActiveProvider(saved);
            openAIConfigurationRepository.save(config);

            return ResponseEntity.ok(java.util.Map.of("success", true, "message", t("srv.config.openai.activated", "Provider activated")));
        } catch (Exception e) {
            return ResponseEntity.status(500).body(
                java.util.Map.of("success", false, "error", e.getMessage())
            );
        }
    }

    @DeleteMapping(path = "/provider/{id}", produces = MediaType.APPLICATION_JSON_VALUE)
    @ResponseBody
    public ResponseEntity<?> deleteProvider(@PathVariable Long id) {
        try {
            AIProvider provider = providerRepository.findById(id)
                .orElseThrow(() -> new Exception(t("srv.config.openai.notFound", "Provider not found")));

            // Don't allow deletion if it's the active provider
            if (provider.isActive()) {
                return ResponseEntity.badRequest().body(
                    java.util.Map.of("success", false, "error", t("srv.config.openai.deleteActive", "Cannot delete active provider. Please deactivate it first."))
                );
            }

            // Clear any reference from OpenAIConfiguration before deleting to avoid FK violation
            openAIConfigurationRepository.findAll().stream().findFirst().ifPresent(config -> {
                if (config.getActiveProvider() != null && config.getActiveProvider().getId().equals(id)) {
                    config.setActiveProvider(null);
                    openAIConfigurationRepository.save(config);
                }
            });

            providerRepository.deleteById(id);
            return ResponseEntity.ok(java.util.Map.of("success", true, "message", t("srv.config.openai.deleted", "Provider deleted")));
        } catch (Exception e) {
            return ResponseEntity.status(500).body(
                java.util.Map.of("success", false, "error", e.getMessage())
            );
        }
    }

    @GetMapping(path = "/provider/{id}", produces = MediaType.APPLICATION_JSON_VALUE)
    @ResponseBody
    public ResponseEntity<?> getProvider(@PathVariable Long id) {
        try {
            AIProvider provider = providerRepository.findById(id)
                .orElseThrow(() -> new Exception(t("srv.config.openai.notFound", "Provider not found")));
            return ResponseEntity.ok(java.util.Map.of("success", true, "provider", toView(provider)));
        } catch (Exception e) {
            return ResponseEntity.status(500).body(
                java.util.Map.of("success", false, "error", e.getMessage())
            );
        }
    }

    @PostMapping("/test")
    public String testOpenAI(@RequestParam String testPrompt, Model model) {
        try {
            String response = openAIUtil.askAI(testPrompt, false);
            OpenAIUtil.AiFailure failure = OpenAIUtil.failureOf(response);
            model.addAttribute("testResult", failure == OpenAIUtil.AiFailure.NOT_CONFIGURED
                    ? t("srv.ai.notConfigured", "No AI provider is configured. Ask an administrator to configure and activate one under Configuration > AI.")
                    : failure == OpenAIUtil.AiFailure.FAILED
                    ? t("srv.ai.test.failed", "The AI provider reported an error: {0}", response == null || response.isBlank() ? "-" : response)
                    : response);
        } catch (Exception e) {
            model.addAttribute("testResult", t("srv.config.openai.error", "Error: {0}", e.getMessage()));
        }

        OpenAIConfiguration config = openAIConfigurationRepository.findAll()
                .stream()
                .findFirst()
                .orElse(new OpenAIConfiguration());

        model.addAttribute("config", config);
        List<AIProvider> allProviders = providerRepository.findAll();
        model.addAttribute("allProviders", allProviders);
        model.addAttribute("activeProvider", config.getActiveProvider());

        return "openai-config";
    }

    // Proposal only: the theme is returned to the form for review and is never persisted here (saving is POST /config/layout).
    @PostMapping(path = "/suggest-theme", consumes = MediaType.MULTIPART_FORM_DATA_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
    @ResponseBody
    public ResponseEntity<?> suggestTheme(@RequestParam("imageFile") MultipartFile imageFile) {
        try {
            if (imageFile == null || imageFile.isEmpty()) {
                return ResponseEntity.badRequest().body(t("srv.config.openai.noImage", "No image uploaded."));
            }

            byte[] imageBytes = imageFile.getBytes();
            String base64Image = java.util.Base64.getEncoder().encodeToString(imageBytes);

            String prompt = """
            Given this company logo image (base64 below), suggest a modern bright theme with nice contrast and beautiful professional colors.
            Respond ONLY with a single JSON object with the keys:
              primaryColor, primaryColorDark, accentColor, backgroundColor, borderColor,
              navViolet, textMain, shineGlare, shineHighlight, secondaryColor,
              fontFamily, fontSizeNav, fontSizeHeadline,
              successGreen, errorRed,
              modalBeige1, modalBeige2, modalBeige3, modalBeige4,
              labelGold, gray777, gray888,
              tableBg1, tableBg2, tableBg3, tableBg4, tableBg5,
              headerGradHighlight, yellowHighlight,
              tableHover1, tableHover2,
              alertBg1, alertBg2, alertColor,
              takenOverBg, dropdownBgHover,org-name-color,org-name-font-size,tool-name-color,tool-name-font-size
              fontSizeBody, fontSizeBtn, spacingBase.
            Colors as valid hex (e.g. #RRGGBB) or rgba(...). Fonts as CSS font-family strings. Font sizes as common CSS units (e.g. 1em, 1.25em, etc).
            Logo image (base64): %s
            """.formatted(base64Image);

            String raw = OpenAIUtil.requireUsable(openAIUtil.askAI(prompt, false));

            String json = raw;
            int start = raw.indexOf('{');
            int end = raw.lastIndexOf('}');
            if (start != -1 && end != -1 && end > start) {
                json = raw.substring(start, end + 1);
            }

            com.fasterxml.jackson.databind.ObjectMapper mapper = new com.fasterxml.jackson.databind.ObjectMapper();
            java.util.Map<String, String> map = parseThemeJson(mapper, json);

            return ResponseEntity.ok()
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(map);

        } catch (OpenAIUtil.AiUnavailableException e) {
            return aiUnavailable(e);
        } catch (Exception e) {
            return ResponseEntity.status(500).body(java.util.Map.of("error", t("srv.config.openai.error", "Error: {0}", e.getMessage())));
        }
    }

    // Proposal only: the theme is returned to the form for review and is never persisted here (saving is POST /config/layout).
    @PostMapping(path = "/suggest-theme-noimage", produces = MediaType.APPLICATION_JSON_VALUE)
    @ResponseBody
    public ResponseEntity<?> suggestThemeNoImage() {
        try {
            String prompt = """
            Suggest a modern, professional, bright UI color theme.
            Respond ONLY with a single JSON object with the keys:
              primaryColor, primaryColorDark, accentColor, backgroundColor, borderColor,
              navViolet, textMain, shineGlare, shineHighlight, secondaryColor,
              fontFamily, fontSizeNav, fontSizeHeadline,
              successGreen, errorRed,
              modalBeige1, modalBeige2, modalBeige3, modalBeige4,
              labelGold, gray777, gray888,
              tableBg1, tableBg2, tableBg3, tableBg4, tableBg5,
              headerGradHighlight, yellowHighlight,
              tableHover1, tableHover2,
              alertBg1, alertBg2, alertColor,
              takenOverBg, dropdownBgHover,org-name-color,org-name-font-size,tool-name-color,tool-name-font-size,
              fontSizeBody, fontSizeBtn, spacingBase.
            Colors as valid hex (e.g. #RRGGBB) or rgba(...). Fonts as CSS font-family strings. Font sizes as common CSS units (e.g. 1em, 1.25em, etc).
            """;

            String raw = OpenAIUtil.requireUsable(openAIUtil.askAI(prompt, false));

            String json = raw;
            int start = raw.indexOf('{');
            int end = raw.lastIndexOf('}');
            if (start != -1 && end != -1 && end > start) {
                json = raw.substring(start, end + 1);
            }

            com.fasterxml.jackson.databind.ObjectMapper mapper = new com.fasterxml.jackson.databind.ObjectMapper();
            java.util.Map<String, String> map = parseThemeJson(mapper, json);
            return ResponseEntity.ok()
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(map);

        } catch (OpenAIUtil.AiUnavailableException e) {
            return aiUnavailable(e);
        } catch (Exception e) {
            return ResponseEntity.status(500).body(java.util.Map.of("error", t("srv.config.openai.error", "Error: {0}", e.getMessage())));
        }
    }

    /** Parses the model's theme answer; anything that is not a JSON object counts as an unusable AI answer. */
    @SuppressWarnings("unchecked")
    private static java.util.Map<String, String> parseThemeJson(com.fasterxml.jackson.databind.ObjectMapper mapper, String json) {
        try {
            java.util.Map<String, Object> raw = mapper.readValue(json, java.util.Map.class);
            java.util.Map<String, String> theme = new java.util.LinkedHashMap<>();
            for (java.util.Map.Entry<String, Object> entry : raw.entrySet()) {
                // values end up in CSS: keep colours / fonts / sizes only, never anything that could close a rule
                if (entry.getValue() instanceof String value && value.length() <= 120 && SAFE_CSS_VALUE.matcher(value).matches()) {
                    theme.put(entry.getKey(), value.trim());
                }
            }
            return theme;
        } catch (Exception e) {
            throw new OpenAIUtil.AiUnavailableException(OpenAIUtil.AiFailure.FAILED, "unparsable theme response: " + json);
        }
    }

    private static final java.util.regex.Pattern SAFE_CSS_VALUE =
            java.util.regex.Pattern.compile("[\\p{L}\\p{N}#%.,()' \\-]+");

    /** Localised JSON error for an AI call that delivered nothing usable (503 not configured, 502 provider failure). */
    private ResponseEntity<?> aiUnavailable(OpenAIUtil.AiUnavailableException e) {
        boolean notConfigured = e.getFailure() == OpenAIUtil.AiFailure.NOT_CONFIGURED;
        System.err.println("[AI] " + (notConfigured ? "not configured: " : "call failed: ") + e.getMessage());
        String message = notConfigured
                ? t("srv.ai.notConfigured", "No AI provider is configured. Ask an administrator to configure and activate one under Configuration > AI.")
                : t("srv.ai.failed", "The AI provider did not return a usable answer. Please try again later or check the AI configuration.");
        return ResponseEntity.status(notConfigured ? 503 : 502).body(java.util.Map.of(
                "success", false, "errorCode", notConfigured ? "AI_NOT_CONFIGURED" : "AI_FAILED", "error", message, "message", message));
    }
}
