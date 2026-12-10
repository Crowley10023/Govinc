package com.govinc.service;

import com.govinc.entity.GeneralConfig;
import com.govinc.i18n.I18nService;
import com.govinc.repository.GeneralConfigRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

/**
 * Provides access to general application configuration with an in-memory cache
 * so session-timeout checks do not require a DB query on every HTTP request.
 */
@Service
public class GeneralConfigService {

    @Autowired
    private GeneralConfigRepository generalConfigRepository;

    @Autowired(required = false)
    private I18nService i18nService;

    private volatile int cachedTimeoutMinutes = 30;
    private volatile boolean initialized = false;

    /** Returns the configured default UI language tag, or null when none is set. */
    public String getDefaultLanguage() {
        return getOrCreate().getDefaultLanguage();
    }

    /** Returns the configured session timeout in minutes (cached). */
    public int getSessionTimeoutMinutes() {
        if (!initialized) {
            refresh();
        }
        return cachedTimeoutMinutes;
    }

    /** Returns the configured lifetime (days) for newly created external assessment URLs. */
    public int getAssessmentUrlLifetimeDays() {
        return Math.max(1, getOrCreate().getAssessmentUrlLifetimeDays());
    }

    /** Forces a reload of the cached config from the database. */
    public void refresh() {
        generalConfigRepository.findByConfigKey("default").ifPresent(c -> {
            cachedTimeoutMinutes = c.getSessionTimeoutMinutes();
            if (i18nService != null) i18nService.setConfiguredDefault(c.getDefaultLanguage());
        });
        initialized = true;
    }

    /**
     * Only absolute http(s) URLs are accepted. The configured URL is rendered as a link target (assessment details,
     * "Create URL", macro result), so a {@code javascript:} or {@code data:} value must never reach a page.
     */
    public static boolean isHttpUrl(String value) {
        if (value == null) {
            return false;
        }
        try {
            java.net.URI uri = new java.net.URI(value.trim());
            String scheme = uri.getScheme();
            return scheme != null && (scheme.equalsIgnoreCase("http") || scheme.equalsIgnoreCase("https"))
                    && uri.getHost() != null && !uri.getHost().isBlank();
        } catch (java.net.URISyntaxException e) {
            return false;
        }
    }

    /** Returns the configured external access URL normalized to end at /assessment-direct; empty when not set or not an http(s) URL. */
    public String getExternalAccessUrl() {
        String value = getOrCreate().getExternalAccessUrl();
        if (value == null) {
            return "";
        }

        String normalized = value.trim();
        if (normalized.isEmpty() || !isHttpUrl(normalized)) {
            return "";
        }

        while (normalized.endsWith("/")) {
            normalized = normalized.substring(0, normalized.length() - 1);
        }

        if (normalized.endsWith("/assessment-direct")) {
            return normalized;
        }

        return normalized + "/assessment-direct";
    }

    public String buildConfiguredExternalAssessmentDirectUrl(String obfuscatedId) {
        String externalAccessUrl = getExternalAccessUrl();
        if (externalAccessUrl.isBlank()) {
            return "";
        }
        return externalAccessUrl + "/" + obfuscatedId;
    }

    public String buildAssessmentDirectUrl(String obfuscatedId, String fallbackBaseUrl) {
        String configuredUrl = buildConfiguredExternalAssessmentDirectUrl(obfuscatedId);
        if (!configuredUrl.isBlank()) {
            return configuredUrl;
        }

        String baseUrl = fallbackBaseUrl == null ? "" : fallbackBaseUrl.trim();
        if (baseUrl.isBlank()) {
            return "/assessment-direct/" + obfuscatedId;
        }

        return baseUrl.stripTrailing() + "/assessment-direct/" + obfuscatedId;
    }

    /** Absolute URL of the assessment page for registered users; relative when no base URL is known. */
    public String buildInternalAssessmentUrl(Long assessmentId, String baseUrl) {
        String base = baseUrl == null ? "" : baseUrl.trim();
        while (base.endsWith("/")) {
            base = base.substring(0, base.length() - 1);
        }
        return base + "/assessment/" + assessmentId;
    }

    /** Returns the persisted config row, creating a default one if absent. */
    public GeneralConfig getOrCreate() {
        return generalConfigRepository.findByConfigKey("default").orElseGet(() -> {
            GeneralConfig c = new GeneralConfig();
            c.setConfigKey("default");
            return generalConfigRepository.save(c);
        });
    }
}
