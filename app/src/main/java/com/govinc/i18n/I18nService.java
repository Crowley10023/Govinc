package com.govinc.i18n;

import com.govinc.service.GeneralConfigService;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.i18n.LocaleContextHolder;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.MissingResourceException;
import java.util.ResourceBundle;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Central i18n facade. Exposed to Thymeleaf as {@code @i18n}, e.g. {@code ${@i18n.languages()}}.
 * Server-rendered text uses {@code #{key}}; client-side strings use keys prefixed with {@value #JS_PREFIX}.
 */
@Component("i18n")
public class I18nService {

    public static final String BUNDLE = "messages";
    public static final String JS_PREFIX = "js.";

    public record Language(String code, String nativeName, boolean active) {}

    /** Native names of the shipped languages: independent of the locale data of the JVM (jdk.localedata may be missing in a slim runtime). */
    private static final Map<String, String> NATIVE_NAMES = Map.of(
            "en", "English", "de", "Deutsch", "fr", "Français", "es", "Español", "cs", "Čeština");

    private final List<Locale> supportedLocales;
    private final Map<String, Map<String, String>> jsMessageCache = new ConcurrentHashMap<>();

    /** Admin-configured default language (General configuration); lazily loaded, never read per request from the DB. */
    @Autowired(required = false)
    private ObjectProvider<GeneralConfigService> generalConfigProvider;
    private volatile Locale configuredDefault;
    private volatile boolean configuredDefaultLoaded;
    private volatile long lastLoadFailure;

    public I18nService(@Value("${app.i18n.locales:en,de}") List<String> localeCodes) {
        List<Locale> locales = new ArrayList<>();
        for (String code : localeCodes) {
            if (code != null && !code.isBlank()) locales.add(Locale.forLanguageTag(code.trim()));
        }
        if (locales.isEmpty()) locales.add(Locale.ENGLISH);
        this.supportedLocales = Collections.unmodifiableList(locales);
    }

    public List<Locale> getSupportedLocales() {
        return supportedLocales;
    }

    /** The configured default language when set and supported, else the first entry of app.i18n.locales. */
    public Locale getDefaultLocale() {
        if (!configuredDefaultLoaded) loadConfiguredDefault();
        Locale configured = configuredDefault;
        return configured != null ? configured : supportedLocales.get(0);
    }

    /** Sets the admin-configured default language (null/blank/unsupported = use the first supported locale). */
    public void setConfiguredDefault(String languageCode) {
        Locale supported = languageCode == null || languageCode.isBlank()
                ? null : findSupported(Locale.forLanguageTag(languageCode.trim()));
        this.configuredDefault = supported;
        this.configuredDefaultLoaded = true;
    }

    private void loadConfiguredDefault() {
        if (generalConfigProvider == null || System.currentTimeMillis() - lastLoadFailure < 60_000) return;
        try {
            GeneralConfigService service = generalConfigProvider.getIfAvailable();
            if (service != null) setConfiguredDefault(service.getOrCreate().getDefaultLanguage());
        } catch (RuntimeException e) {
            lastLoadFailure = System.currentTimeMillis();
        }
    }

    /** Returns the supported locale for a language tag such as "de" or "de-CH", or null when unsupported/blank. */
    public Locale findSupported(String languageTag) {
        if (languageTag == null || languageTag.isBlank()) return null;
        return findSupported(Locale.forLanguageTag(languageTag.trim()));
    }

    /** Returns the supported locale matching the candidate's language, or null. */
    public Locale findSupported(Locale candidate) {
        if (candidate == null || candidate.getLanguage().isEmpty()) return null;
        for (Locale supported : supportedLocales) {
            if (supported.getLanguage().equals(candidate.getLanguage())) return supported;
        }
        return null;
    }

    public Locale current() {
        Locale supported = findSupported(LocaleContextHolder.getLocale());
        return supported != null ? supported : getDefaultLocale();
    }

    public List<Language> languages() {
        Locale active = current();
        List<Language> result = new ArrayList<>();
        for (Locale locale : supportedLocales) {
            String name = NATIVE_NAMES.get(locale.getLanguage());
            if (name == null) {
                name = locale.getDisplayLanguage(locale);
                if (!name.isEmpty()) name = name.substring(0, 1).toUpperCase(locale) + name.substring(1);
            }
            result.add(new Language(locale.toLanguageTag(), name, locale.equals(active)));
        }
        return result;
    }

    /** All {@code js.*} messages for the current locale (with base-bundle fallback), for client-side use. */
    public Map<String, String> jsMessages() {
        Locale locale = current();
        return jsMessageCache.computeIfAbsent(locale.toLanguageTag(), tag -> loadJsMessages(locale));
    }

    private Map<String, String> loadJsMessages(Locale locale) {
        Map<String, String> messages = new TreeMap<>();
        try {
            ResourceBundle bundle = ResourceBundle.getBundle(BUNDLE, locale,
                    ResourceBundle.Control.getNoFallbackControl(ResourceBundle.Control.FORMAT_PROPERTIES));
            for (String key : bundle.keySet()) {
                if (key.startsWith(JS_PREFIX)) messages.put(key.substring(JS_PREFIX.length()), bundle.getString(key));
            }
        } catch (MissingResourceException ignored) {
            // No bundle available: client falls back to inline defaults
        }
        return Collections.unmodifiableMap(messages);
    }
}
