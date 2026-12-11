package com.govinc.translation;

import com.govinc.catalog.SecurityCatalog;
import com.govinc.i18n.I18nService;
import org.springframework.stereotype.Component;
import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.context.request.RequestContextHolder;

import java.util.Locale;

/**
 * View helper of the content translation, exposed to Thymeleaf as {@code @content} and used by controllers and exports:
 * every page that shows catalog content asks here, per text, with the catalog the text belongs to. The content language
 * is the language of the current request (UI language of the user, the language switcher or the browser of an
 * interviewee); there is no per-assessment language. One {@link ContentLookup} per request and catalog is kept in the
 * request, so a page needs at most one query per entity type.
 */
@Component("content")
public class ContentTexts {

    private final ContentTranslationService service;
    private final CatalogContent catalogContent;
    private final I18nService i18n;

    public ContentTexts(ContentTranslationService service, CatalogContent catalogContent, I18nService i18n) {
        this.service = service;
        this.catalogContent = catalogContent;
        this.i18n = i18n;
    }

    /** The content language of the current request (a UI language code). */
    public String language() {
        Locale locale = i18n.current();
        return TranslationTypes.normalizeLanguage(locale.getLanguage());
    }

    /** The lookup of this request for a catalog, in the content language of the request. */
    public ContentLookup lookup(SecurityCatalog catalog) {
        return lookup(catalog, language());
    }

    /** The lookup for a catalog in an explicit language (exports, requests with a language parameter); cached per request. */
    public ContentLookup lookup(SecurityCatalog catalog, String language) {
        String code = TranslationTypes.normalizeLanguage(language);
        RequestAttributes attributes = RequestContextHolder.getRequestAttributes();
        String key = "content.lookup." + (catalog == null ? "none" : catalog.getId()) + "." + code;
        if (attributes != null) {
            Object cached = attributes.getAttribute(key, RequestAttributes.SCOPE_REQUEST);
            if (cached instanceof ContentLookup lookup) return lookup;
        }
        ContentLookup lookup = create(catalog, code);
        if (attributes != null) attributes.setAttribute(key, lookup, RequestAttributes.SCOPE_REQUEST);
        return lookup;
    }

    private ContentLookup create(SecurityCatalog catalog, String language) {
        if (catalog == null || catalog.getId() == null) return service.lookup(null, null, null, null);
        ContentLookup lookup = service.lookup(catalog.getId(), catalog.getSourceLanguage(), catalog.translationLanguageList(), language);
        if (lookup.active()) {
            catalogContent.scope(catalog.getId()).ifPresent(scope -> scope.ids().forEach(lookup::prefetch));
        }
        return lookup;
    }

    /** True when the content of this catalog is shown in a language other than its source language (translations are looked up). */
    public boolean active(SecurityCatalog catalog) {
        return lookup(catalog).active();
    }

    /**
     * Lookup for lists that show only the texts of the catalog itself (name, description, headline): prefetches nothing
     * but the catalog's own translations, so a list of many catalogs does not load the content of each.
     */
    private ContentLookup shallow(SecurityCatalog catalog) {
        String language = language();
        RequestAttributes attributes = RequestContextHolder.getRequestAttributes();
        String key = "content.shallow." + catalog.getId() + "." + language;
        if (attributes != null && attributes.getAttribute(key, RequestAttributes.SCOPE_REQUEST) instanceof ContentLookup cached) return cached;
        ContentLookup lookup = service.lookup(catalog.getId(), catalog.getSourceLanguage(), catalog.translationLanguageList(), language);
        lookup.prefetch(TranslationTypes.CATALOG, java.util.List.of(catalog.getId()));
        if (attributes != null) attributes.setAttribute(key, lookup, RequestAttributes.SCOPE_REQUEST);
        return lookup;
    }

    /** Name, description or headline of the catalog in the content language (for catalog lists). */
    public String catalogText(SecurityCatalog catalog, String field, String source) {
        return shallow(catalog).resolve(TranslationTypes.CATALOG, catalog.getId(), field, source).text();
    }

    /** {@code lang} attribute of a catalog text (see {@link #lang}). */
    public String catalogLang(SecurityCatalog catalog, String field, String source) {
        Resolved resolved = shallow(catalog).resolve(TranslationTypes.CATALOG, catalog.getId(), field, source);
        if (resolved.translated()) return resolved.language();
        String sourceLanguage = resolved.sourceLanguage();
        return sourceLanguage != null && !sourceLanguage.equals(language()) ? sourceLanguage : null;
    }

    /** True when the catalog text is shown as a machine translation (marker next to it). */
    public boolean catalogMachine(SecurityCatalog catalog, String field, String source) {
        return shallow(catalog).resolve(TranslationTypes.CATALOG, catalog.getId(), field, source).machine();
    }

    public Resolved resolve(SecurityCatalog catalog, String type, Long id, String field, String source) {
        return lookup(catalog).resolve(type, id, field, source);
    }

    /** The text to show (translation or original). */
    public String text(SecurityCatalog catalog, String type, Long id, String field, String source) {
        return resolve(catalog, type, id, field, source).text();
    }

    /** The original text when {@link #text} returns a translation, else null: for the "Show original" toggle. */
    public String original(SecurityCatalog catalog, String type, Long id, String field, String source) {
        Resolved resolved = resolve(catalog, type, id, field, source);
        return resolved.translated() ? resolved.original() : null;
    }

    /**
     * Value of the {@code lang} attribute for the shown text: the content language for a translation, the source language
     * for an original that is not in the language of the page; null (no attribute) when it is the language of the page.
     */
    public String lang(SecurityCatalog catalog, String type, Long id, String field, String source) {
        Resolved resolved = resolve(catalog, type, id, field, source);
        if (resolved.translated()) return resolved.language();
        String sourceLanguage = resolved.sourceLanguage();
        return sourceLanguage != null && !sourceLanguage.equals(language()) ? sourceLanguage : null;
    }

    /** Language of the original text of the catalog (null when not set); for the "Show original" toggle. */
    public String sourceLanguage(SecurityCatalog catalog) {
        return catalog == null ? null : catalog.getSourceLanguage();
    }
}
