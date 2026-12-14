package com.govinc.translation;

import com.govinc.catalog.SecurityCapabilityRepository;
import com.govinc.catalog.SecurityCatalog;
import com.govinc.catalog.SecurityCatalogRepository;
import com.govinc.catalog.SecurityControlDomainRepository;
import com.govinc.catalog.SecurityControlRepository;
import com.govinc.maturity.MaturityAnswerRepository;
import com.govinc.maturity.MaturityModel;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.Comparator;
import java.util.List;
import java.util.Optional;

/** Finds the catalog an entity belongs to (a control or domain may be in several: the first one with a source language wins). */
@Component
public class CatalogScopeResolver {

    private final SecurityCatalogRepository catalogs;
    private final SecurityControlRepository controls;
    private final SecurityControlDomainRepository domains;
    private final SecurityCapabilityRepository capabilities;
    private final MaturityAnswerRepository answers;

    public CatalogScopeResolver(SecurityCatalogRepository catalogs, SecurityControlRepository controls,
                                SecurityControlDomainRepository domains, SecurityCapabilityRepository capabilities,
                                MaturityAnswerRepository answers) {
        this.catalogs = catalogs;
        this.controls = controls;
        this.domains = domains;
        this.capabilities = capabilities;
        this.answers = answers;
    }

    @Transactional(readOnly = true)
    public Optional<Long> catalogOf(String type, Long id) {
        if (id == null) return Optional.empty();
        try {
            return switch (type) {
                case TranslationTypes.CATALOG -> Optional.of(id);
                case TranslationTypes.CONTROL -> controls.findById(id).flatMap(c -> pick(c.getSecurityCatalogs().stream().toList()));
                case TranslationTypes.DOMAIN -> domains.findById(id).flatMap(d -> pick(d.getSecurityControls().stream()
                        .flatMap(c -> c.getSecurityCatalogs().stream()).distinct().toList()));
                case TranslationTypes.CAPABILITY -> capabilities.findById(id)
                        .map(c -> c.getSecurityCatalog() == null ? null : c.getSecurityCatalog().getId());
                case TranslationTypes.MATURITY_ANSWER -> answers.findById(id).flatMap(a -> pick(a.getMaturityModels().stream()
                        .map(MaturityModel::getId).flatMap(modelId -> catalogs.findByMaturityModelId(modelId).stream()).distinct().toList()));
                default -> Optional.empty();
            };
        } catch (RuntimeException e) {
            return Optional.empty();
        }
    }

    private static Optional<Long> pick(List<SecurityCatalog> candidates) {
        return candidates.stream()
                .sorted(Comparator.comparing((SecurityCatalog c) -> c.getSourceLanguage() == null).thenComparing(SecurityCatalog::getId))
                .map(SecurityCatalog::getId).findFirst();
    }
}
