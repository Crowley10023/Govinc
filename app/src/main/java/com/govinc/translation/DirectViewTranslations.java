package com.govinc.translation;

import com.govinc.catalog.SecurityCatalog;
import com.govinc.catalog.SecurityControl;
import com.govinc.catalog.SecurityControlDomain;
import com.govinc.maturity.MaturityAnswer;
import org.springframework.stereotype.Component;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * The translation part of the direct-view data payload (CR-008 point 5.4). The original texts stay where they always were
 * ({@code controls[].name}, {@code securityControlDomains[].description}, {@code maturityAnswers[].answer}, ...), because
 * the answers are exchanged by their stored text; the translations are added next to them:
 * <pre>
 * contentLanguage, sourceLanguage,
 * translation: { language, sourceLanguage, count, controls: {id: {name, detail, status, stale, machine}},
 *                domains: {id: {name, description, ...}}, maturityAnswers: {id: {answer, description, ...}},
 *                catalogHeadline: {text, status, stale, machine} }
 * </pre>
 * {@code translation} is present only when the content language differs from the source language of the catalog and is a
 * language that is looked up; a field that has no usable translation is simply absent (the page shows the original).
 * Interviewees only get catalog content; comments and answers are never part of it.
 */
@Component
public class DirectViewTranslations {

    private final ContentTexts content;

    public DirectViewTranslations(ContentTexts content) {
        this.content = content;
    }

    public Map<String, Object> payload(SecurityCatalog catalog, Collection<SecurityControl> controls,
                                       Collection<SecurityControlDomain> domains, Collection<MaturityAnswer> answers) {
        Map<String, Object> out = new LinkedHashMap<>();
        String language = content.language();
        out.put("contentLanguage", language);
        out.put("sourceLanguage", catalog == null ? null : catalog.getSourceLanguage());
        if (catalog == null) return out;
        ContentLookup lookup = content.lookup(catalog, language);
        if (!lookup.active()) return out;

        int count = 0;
        Map<String, Object> translation = new LinkedHashMap<>();
        translation.put("language", language);
        translation.put("sourceLanguage", catalog.getSourceLanguage());

        Map<String, Object> controlTexts = new LinkedHashMap<>();
        for (SecurityControl control : controls) {
            Map<String, Object> entry = entry(lookup, TranslationTypes.CONTROL, control.getId(),
                    TranslationTypes.FIELD_NAME, control.getName(), TranslationTypes.FIELD_DETAIL, control.getDetail());
            if (!entry.isEmpty()) {
                controlTexts.put(String.valueOf(control.getId()), entry);
                count++;
            }
        }
        Map<String, Object> domainTexts = new LinkedHashMap<>();
        for (SecurityControlDomain domain : domains) {
            Map<String, Object> entry = entry(lookup, TranslationTypes.DOMAIN, domain.getId(),
                    TranslationTypes.FIELD_NAME, domain.getName(), TranslationTypes.FIELD_DESCRIPTION, domain.getDescription());
            if (!entry.isEmpty()) {
                domainTexts.put(String.valueOf(domain.getId()), entry);
                count++;
            }
        }
        Map<String, Object> answerTexts = new LinkedHashMap<>();
        for (MaturityAnswer answer : answers) {
            Map<String, Object> entry = entry(lookup, TranslationTypes.MATURITY_ANSWER, answer.getId(),
                    TranslationTypes.FIELD_ANSWER, answer.getAnswer(), TranslationTypes.FIELD_DESCRIPTION, answer.getDescription());
            if (!entry.isEmpty()) {
                answerTexts.put(String.valueOf(answer.getId()), entry);
                count++;
            }
        }
        Resolved headline = lookup.resolve(TranslationTypes.CATALOG, catalog.getId(), TranslationTypes.FIELD_HEADLINE, catalog.getHeadline());
        if (headline.translated()) {
            Map<String, Object> entry = new LinkedHashMap<>();
            entry.put("text", headline.text());
            addMeta(entry, headline);
            translation.put("catalogHeadline", entry);
            count++;
        }
        translation.put("controls", controlTexts);
        translation.put("domains", domainTexts);
        translation.put("maturityAnswers", answerTexts);
        translation.put("count", count);
        out.put("translation", translation);
        return out;
    }

    private static Map<String, Object> entry(ContentLookup lookup, String type, Long id, String firstField, String first, String secondField, String second) {
        Map<String, Object> entry = new LinkedHashMap<>();
        Resolved a = lookup.resolve(type, id, firstField, first);
        Resolved b = lookup.resolve(type, id, secondField, second);
        if (a.translated()) entry.put(firstField, a.text());
        if (b.translated()) entry.put(secondField, b.text());
        if (entry.isEmpty()) return entry;
        Resolved main = a.translated() ? a : b;
        addMeta(entry, main);
        if (a.translated() && b.translated()) {
            entry.put("stale", a.stale() || b.stale());
            entry.put("machine", a.machine() || b.machine());
        }
        return entry;
    }

    private static void addMeta(Map<String, Object> entry, Resolved resolved) {
        entry.put("status", resolved.status() == null ? null : resolved.status().name());
        entry.put("stale", resolved.stale());
        entry.put("machine", resolved.machine());
    }
}
