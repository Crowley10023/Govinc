package com.govinc.process.entity;

import com.govinc.assessment.AssessmentRepository;
import com.govinc.assessment.AssessmentStereotypeRepository;
import com.govinc.catalog.SecurityCapabilityRepository;
import com.govinc.catalog.SecurityCatalogRepository;
import com.govinc.catalog.SecurityControlDomainRepository;
import com.govinc.catalog.SecurityControlRepository;
import com.govinc.compliance.ComplianceCheckRepository;
import com.govinc.governance.GovernanceProjectRepository;
import com.govinc.governance.GovernanceTaskRepository;
import com.govinc.maturity.MaturityModelRepository;
import com.govinc.organization.OrgServiceAssessmentRepository;
import com.govinc.organization.OrgServiceRepository;
import com.govinc.organization.OrgUnitRepository;
import com.govinc.user.Role;
import com.govinc.user.UserRepository;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Supplier;

/** One {@link EntityResolver} per {@link EntityType}; answers existence, label, search and catalog membership of references. */
@Component
public class EntityResolverRegistry implements ReferenceChecker {

    /** An entity offered by the editor's pickers: its reference text and its label. */
    public record Option(String ref, String label) { }

    private final Map<EntityType, EntityResolver<?>> resolvers = new EnumMap<>(EntityType.class);

    public EntityResolverRegistry(SecurityCatalogRepository catalogs, SecurityControlRepository controls,
                                  SecurityControlDomainRepository domains, SecurityCapabilityRepository capabilities,
                                  MaturityModelRepository maturityModels, AssessmentStereotypeRepository stereotypes,
                                  OrgUnitRepository orgUnits, OrgServiceRepository orgServices,
                                  OrgServiceAssessmentRepository orgServiceAssessments, AssessmentRepository assessments,
                                  GovernanceProjectRepository projects, GovernanceTaskRepository tasks,
                                  ComplianceCheckRepository complianceChecks, UserRepository users) {
        register(new EntityResolver<>(EntityType.SECURITY_CATALOG, catalogs::findById, catalogs::findAll,
                c -> c.getName() + " " + nullToEmpty(c.getRevision()), CatalogScope::of));
        register(new EntityResolver<>(EntityType.SECURITY_CONTROL, controls::findById, controls::findAll,
                c -> nullToEmpty(c.getReference()) + " " + c.getName(), CatalogScope::of));
        register(new EntityResolver<>(EntityType.SECURITY_CONTROL_DOMAIN, domains::findById, domains::findAll,
                d -> d.getName(), CatalogScope::of));
        register(new EntityResolver<>(EntityType.SECURITY_CAPABILITY, capabilities::findById, capabilities::findAll,
                c -> c.getName(), c -> CatalogScope.of(c.getSecurityCatalog())));
        register(new EntityResolver<>(EntityType.MATURITY_MODEL, maturityModels::findById, maturityModels::findAll,
                m -> m.getName(), m -> CatalogScope.of(m.getSecurityCatalog())));
        register(new EntityResolver<>(EntityType.ASSESSMENT_STEREOTYPE, stereotypes::findById, stereotypes::findAll,
                s -> s.getName(), s -> CatalogScope.of(s.getSecurityCatalog())));
        register(new EntityResolver<>(EntityType.ORG_UNIT, orgUnits::findById, orgUnits::findAll, o -> o.getName(), null));
        register(new EntityResolver<>(EntityType.ORG_SERVICE, orgServices::findById, orgServices::findAll, s -> s.getName(), null));
        register(new EntityResolver<>(EntityType.ORG_SERVICE_ASSESSMENT, orgServiceAssessments::findById, orgServiceAssessments::findAll,
                a -> a.getOrgService() != null ? a.getOrgService().getName() : "#" + a.getId(), null));
        register(new EntityResolver<>(EntityType.ASSESSMENT, assessments::findById, assessments::findAll,
                a -> a.getName(), CatalogScope::of));
        register(new EntityResolver<>(EntityType.GOVERNANCE_PROJECT, projects::findById, projects::findAll, p -> p.getName(), null));
        register(new EntityResolver<>(EntityType.GOVERNANCE_TASK, tasks::findById, tasks::findAll,
                t -> t.getTitle(), t -> CatalogScope.of(t)));
        register(new EntityResolver<>(EntityType.COMPLIANCE_CHECK, complianceChecks::findById, complianceChecks::findAll,
                c -> c.getName(), c -> CatalogScope.of(c.getSecurityCatalog())));
        register(new EntityResolver<>(EntityType.USER, users::findById, users::findAll,
                u -> (nullToEmpty(u.getFirstName()) + " " + nullToEmpty(u.getLastName())).trim(), null));
    }

    private <T> void register(EntityResolver<T> resolver) {
        resolvers.put(resolver.type(), resolver);
    }

    public EntityResolver<?> resolver(EntityType type) {
        return resolvers.get(type);
    }

    @Override
    @Transactional(readOnly = true)
    public boolean exists(EntityRef ref) {
        if (ref.type() == EntityType.ROLE) {
            return isRole(ref.key());
        }
        EntityResolver<?> resolver = resolvers.get(ref.type());
        return resolver != null && resolver.find(ref.id()).isPresent();
    }

    @Override
    @Transactional(readOnly = true)
    public boolean belongsToCatalogs(EntityRef ref, Set<Long> catalogIds) {
        if (ref.type() == EntityType.ROLE) {
            return true;
        }
        EntityResolver<?> resolver = resolvers.get(ref.type());
        return resolver != null && resolver.belongsToCatalogs(ref.id(), catalogIds);
    }

    /** Display label for the editor and the run log; the reference text itself when the entity no longer exists. */
    @Transactional(readOnly = true)
    public String label(EntityRef ref) {
        if (ref.type() == EntityType.ROLE) {
            return isRole(ref.key()) ? Role.valueOf(ref.key()).getDisplayName() : ref.toString();
        }
        EntityResolver<?> resolver = resolvers.get(ref.type());
        return resolver == null ? ref.toString() : resolver.label(ref.id()).orElse(ref.toString());
    }

    /**
     * Entities of a type whose label contains the query (case-insensitive), sorted by label and capped; an empty
     * query lists the first ones. Roles are always listed in full.
     */
    @Transactional(readOnly = true)
    public List<Option> search(EntityType type, String query, int limit) {
        int max = Math.max(1, Math.min(limit, 50));
        String needle = query == null ? "" : query.trim().toLowerCase(Locale.ROOT);
        if (type == EntityType.ROLE) {
            List<Option> roles = new ArrayList<>();
            for (Role role : Role.values()) {
                if (role.getDisplayName().toLowerCase(Locale.ROOT).contains(needle)) {
                    roles.add(new Option(new EntityRef(EntityType.ROLE, role.name()).toString(), role.getDisplayName()));
                }
            }
            return roles;
        }
        EntityResolver<?> resolver = resolvers.get(type);
        return resolver == null ? List.of() : resolver.search(needle, max);
    }

    private static boolean isRole(String key) {
        try {
            Role.valueOf(key);
            return true;
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    private static String nullToEmpty(String value) {
        return value == null ? "" : value;
    }

    /** Resolver for one entity type. A null membership function means the type has no catalog relation. */
    public static final class EntityResolver<T> {
        private final EntityType type;
        private final Function<Long, Optional<T>> finder;
        private final Supplier<List<T>> lister;
        private final Function<T, String> labeller;
        private final Function<T, Set<Long>> catalogs;

        EntityResolver(EntityType type, Function<Long, Optional<T>> finder, Supplier<List<T>> lister,
                       Function<T, String> labeller, Function<T, Set<Long>> catalogs) {
            this.type = type;
            this.finder = finder;
            this.lister = lister;
            this.labeller = labeller;
            this.catalogs = catalogs;
        }

        public EntityType type() { return type; }

        public Optional<T> find(Long id) {
            return id == null ? Optional.empty() : finder.apply(id);
        }

        public Optional<String> label(Long id) {
            return find(id).map(entity -> labeller.apply(entity).trim());
        }

        List<Option> search(String needle, int limit) {
            return lister.get().stream()
                    .map(entity -> new Option(EntityRef.of(type, idOf(entity)).toString(), nullToEmpty(labeller.apply(entity)).trim()))
                    .filter(option -> needle.isEmpty() || option.label().toLowerCase(Locale.ROOT).contains(needle))
                    .sorted(Comparator.comparing(option -> option.label().toLowerCase(Locale.ROOT)))
                    .limit(limit).toList();
        }

        public boolean belongsToCatalogs(Long id, Set<Long> catalogIds) {
            Optional<T> entity = find(id);
            if (entity.isEmpty()) {
                return false;
            }
            if (catalogs == null) {
                return true;
            }
            Set<Long> own = catalogs.apply(entity.get());
            return own.stream().anyMatch(catalogIds::contains);
        }

        private static Long idOf(Object entity) {
            try {
                return (Long) entity.getClass().getMethod("getId").invoke(entity);
            } catch (ReflectiveOperationException e) {
                throw new IllegalStateException("Entity without getId: " + entity.getClass(), e);
            }
        }
    }
}
