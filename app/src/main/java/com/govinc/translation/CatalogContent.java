package com.govinc.translation;

import com.govinc.catalog.SecurityCapability;
import com.govinc.catalog.SecurityCapabilityRepository;
import com.govinc.catalog.SecurityCatalog;
import com.govinc.catalog.SecurityCatalogRepository;
import com.govinc.catalog.SecurityControl;
import com.govinc.catalog.SecurityControlDomain;
import com.govinc.maturity.MaturityAnswer;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * The translatable content of one security catalog (CR-008 point 5.1): the catalog texts, its controls, the domains of
 * the controls, the capabilities and the answers of its maturity model. Only catalog content: never answers, comments
 * or personal data.
 */
@Component
public class CatalogContent {

    /** One translatable text. */
    public record Field(String type, Long id, String field, String text) {
        public String key() {
            return type + ":" + id + ":" + field;
        }

        public int maxLength() {
            return TranslationTypes.maxLength(type, field);
        }
    }

    /** What the lookup of a catalog needs: the source language, the languages kept up to date, and the ids per entity type. */
    public record Scope(Long catalogId, String sourceLanguage, List<String> catalogLanguages, String glossary, Map<String, Set<Long>> ids) {
    }

    private final SecurityCatalogRepository catalogs;
    private final SecurityCapabilityRepository capabilities;

    public CatalogContent(SecurityCatalogRepository catalogs, SecurityCapabilityRepository capabilities) {
        this.catalogs = catalogs;
        this.capabilities = capabilities;
    }

    @Transactional(readOnly = true)
    public List<Field> collect(Long catalogId) {
        Optional<SecurityCatalog> catalog = catalogs.findById(catalogId);
        return catalog.map(this::collect).orElseGet(List::of);
    }

    /** The texts of the catalog; blank texts are left out. Must run inside a transaction (lazy collections). */
    public List<Field> collect(SecurityCatalog catalog) {
        Map<String, Field> fields = new LinkedHashMap<>();
        add(fields, TranslationTypes.CATALOG, catalog.getId(), TranslationTypes.FIELD_NAME, catalog.getName());
        add(fields, TranslationTypes.CATALOG, catalog.getId(), TranslationTypes.FIELD_DESCRIPTION, catalog.getDescription());
        add(fields, TranslationTypes.CATALOG, catalog.getId(), TranslationTypes.FIELD_HEADLINE, catalog.getHeadline());
        Set<Long> domainsSeen = new LinkedHashSet<>();
        for (SecurityControl control : catalog.getSecurityControls()) {
            add(fields, TranslationTypes.CONTROL, control.getId(), TranslationTypes.FIELD_NAME, control.getName());
            add(fields, TranslationTypes.CONTROL, control.getId(), TranslationTypes.FIELD_DETAIL, control.getDetail());
            addDomain(fields, domainsSeen, control.getSecurityControlDomain());
        }
        for (SecurityCapability capability : capabilities.findBySecurityCatalogId(catalog.getId())) {
            add(fields, TranslationTypes.CAPABILITY, capability.getId(), TranslationTypes.FIELD_NAME, capability.getName());
            add(fields, TranslationTypes.CAPABILITY, capability.getId(), TranslationTypes.FIELD_DESCRIPTION, capability.getDescription());
        }
        if (catalog.getMaturityModel() != null) {
            for (MaturityAnswer answer : catalog.getMaturityModel().getMaturityAnswers()) {
                add(fields, TranslationTypes.MATURITY_ANSWER, answer.getId(), TranslationTypes.FIELD_ANSWER, answer.getAnswer());
                add(fields, TranslationTypes.MATURITY_ANSWER, answer.getId(), TranslationTypes.FIELD_DESCRIPTION, answer.getDescription());
            }
        }
        return new ArrayList<>(fields.values());
    }

    @Transactional(readOnly = true)
    public Optional<Scope> scope(Long catalogId) {
        return catalogs.findById(catalogId).map(catalog -> {
            Map<String, Set<Long>> ids = new LinkedHashMap<>();
            for (Field field : collect(catalog)) {
                ids.computeIfAbsent(field.type(), type -> new LinkedHashSet<>()).add(field.id());
            }
            return new Scope(catalog.getId(), catalog.getSourceLanguage(), catalog.translationLanguageList(), catalog.getTranslationGlossary(), ids);
        });
    }

    private void addDomain(Map<String, Field> fields, Set<Long> seen, SecurityControlDomain domain) {
        if (domain == null || !seen.add(domain.getId())) return;
        add(fields, TranslationTypes.DOMAIN, domain.getId(), TranslationTypes.FIELD_NAME, domain.getName());
        add(fields, TranslationTypes.DOMAIN, domain.getId(), TranslationTypes.FIELD_DESCRIPTION, domain.getDescription());
    }

    private static void add(Map<String, Field> fields, String type, Long id, String name, String text) {
        if (id == null || text == null || text.isBlank()) return;
        Field field = new Field(type, id, name, text);
        fields.putIfAbsent(field.key(), field);
    }
}
