package com.govinc.translation;

import com.govinc.entity.GeneralConfig;
import com.govinc.i18n.I18nService;
import com.govinc.repository.GeneralConfigRepository;
import com.govinc.service.GeneralConfigService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * The "enabled content languages" of the general configuration (CR-008 point 5.3b): a subset of the five UI languages
 * into which all catalog content is translated automatically. Read through a short-lived cache, because the direct view
 * asks for it on every request.
 */
@Service
public class ContentLanguages {

    private static final Logger log = LoggerFactory.getLogger(ContentLanguages.class);
    private static final long CACHE_MS = 30_000;

    private final GeneralConfigService generalConfigService;
    private final GeneralConfigRepository repository;
    private final I18nService i18nService;

    private volatile Set<String> cached = Set.of();
    private volatile long cachedAt;
    private volatile boolean loaded;

    public ContentLanguages(GeneralConfigService generalConfigService, GeneralConfigRepository repository, I18nService i18nService) {
        this.generalConfigService = generalConfigService;
        this.repository = repository;
        this.i18nService = i18nService;
    }

    /** The enabled content languages (never null); empty until an administrator enables some. */
    public Set<String> enabled() {
        if (!loaded || System.currentTimeMillis() - cachedAt > CACHE_MS) refresh();
        return cached;
    }

    public boolean isEnabled(String language) {
        return language != null && enabled().contains(language);
    }

    /** The languages a user may choose from: the UI languages that are content languages. */
    public List<String> available() {
        List<String> languages = new ArrayList<>();
        for (Locale locale : i18nService.getSupportedLocales()) {
            String code = locale.getLanguage();
            if (TranslationTypes.isContentLanguage(code) && !languages.contains(code)) languages.add(code);
        }
        return languages;
    }

    public void refresh() {
        try {
            cached = Collections.unmodifiableSet(parse(generalConfigService.getOrCreate().getContentLanguages()));
        } catch (RuntimeException e) {
            log.debug("[translation] content languages could not be read: {}", e.toString());
        }
        cachedAt = System.currentTimeMillis();
        loaded = true;
    }

    /**
     * Saves the enabled languages (unsupported codes are ignored) and returns those that were not enabled before: the
     * caller starts the translation of the existing content for them.
     */
    public List<String> set(Collection<String> codes) {
        Set<String> wanted = new LinkedHashSet<>();
        List<String> available = available();
        if (codes != null) {
            for (String code : codes) {
                String language = TranslationTypes.normalizeLanguage(code);
                if (language != null && available.contains(language)) wanted.add(language);
            }
        }
        GeneralConfig config = generalConfigService.getOrCreate();
        Set<String> before = parse(config.getContentLanguages());
        config.setContentLanguages(wanted.isEmpty() ? null : String.join(",", wanted));
        repository.save(config);
        refresh();
        List<String> added = new ArrayList<>();
        for (String language : wanted) {
            if (!before.contains(language)) added.add(language);
        }
        return added;
    }

    /** The comma separated form of the given language codes (unsupported ones are left out); null when none is left. */
    public String toCsv(Collection<?> codes) {
        Set<String> wanted = new LinkedHashSet<>();
        List<String> available = available();
        if (codes != null) {
            for (Object code : codes) {
                String language = code instanceof String text ? TranslationTypes.normalizeLanguage(text) : null;
                if (language != null && available.contains(language)) wanted.add(language);
            }
        }
        return wanted.isEmpty() ? null : String.join(",", wanted);
    }

    /** The languages in {@code after} that are not in {@code before} (both comma separated). */
    public List<String> added(String before, String after) {
        Set<String> previous = parse(before);
        List<String> added = new ArrayList<>();
        for (String language : parse(after)) if (!previous.contains(language)) added.add(language);
        return added;
    }

    static Set<String> parse(String csv) {
        Set<String> languages = new LinkedHashSet<>();
        if (csv != null) {
            for (String code : csv.split(",")) {
                String language = TranslationTypes.normalizeLanguage(code);
                if (TranslationTypes.isContentLanguage(language)) languages.add(language);
            }
        }
        return languages;
    }
}
