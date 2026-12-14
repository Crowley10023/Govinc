package com.govinc.process.entity;

import com.govinc.assessment.Assessment;
import com.govinc.governance.GovernanceTask;
import com.govinc.organization.OrgUnit;
import com.govinc.user.ExternalInterviewee;
import com.govinc.user.User;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;

/**
 * The whitelist of context paths a definition may use (for example {@code trigger.assessment.createdBy}) and their
 * resolution against a {@link ProcessContext}. Nothing outside this list can be reached; there is no reflection.
 */
public final class ContextPaths {

    /** Entity-valued path: the entity type it yields and how to resolve it. */
    public record EntityPath(EntityType type, Function<ProcessContext, List<EntityRef>> resolver) { }

    private static final Map<String, EntityPath> ENTITY_PATHS = new LinkedHashMap<>();
    private static final Map<String, Function<ProcessContext, List<String>>> EMAIL_PATHS = new LinkedHashMap<>();

    static {
        entity("trigger.actor", EntityType.USER, c -> one(EntityType.USER, id(c.actor())));
        entity("trigger.assessment", EntityType.ASSESSMENT, c -> one(EntityType.ASSESSMENT, id(c.assessment())));
        entity("trigger.assessment.createdBy", EntityType.USER, c -> one(EntityType.USER, id(a(c, Assessment::getCreatedBy))));
        entity("trigger.assessment.closedBy", EntityType.USER, c -> one(EntityType.USER, id(a(c, Assessment::getClosedBy))));
        entity("trigger.assessment.users", EntityType.USER, c -> many(EntityType.USER, a(c, Assessment::getUsers)));
        entity("trigger.assessment.interviewees", EntityType.USER, c -> many(EntityType.USER, a(c, Assessment::getInterviewees)));
        entity("trigger.assessment.orgUnit", EntityType.ORG_UNIT, c -> one(EntityType.ORG_UNIT, id(a(c, Assessment::getOrgUnit))));
        entity("trigger.assessment.orgUnit.leader", EntityType.USER,
                c -> one(EntityType.USER, id(chain(a(c, Assessment::getOrgUnit), OrgUnit::getLeader))));
        entity("trigger.assessment.securityCatalog", EntityType.SECURITY_CATALOG,
                c -> one(EntityType.SECURITY_CATALOG, id(a(c, Assessment::getSecurityCatalog))));
        entity("trigger.task", EntityType.GOVERNANCE_TASK, c -> one(EntityType.GOVERNANCE_TASK, id(c.task())));
        entity("trigger.task.assignedUser", EntityType.USER, c -> one(EntityType.USER, id(t(c, GovernanceTask::getAssignedUser))));
        entity("trigger.task.createdBy", EntityType.USER, c -> one(EntityType.USER, id(t(c, GovernanceTask::getCreatedBy))));
        entity("trigger.task.assessment", EntityType.ASSESSMENT, c -> one(EntityType.ASSESSMENT, id(t(c, GovernanceTask::getAssessment))));
        entity("trigger.task.assessment.createdBy", EntityType.USER,
                c -> one(EntityType.USER, id(chain(t(c, GovernanceTask::getAssessment), Assessment::getCreatedBy))));
        entity("trigger.task.project", EntityType.GOVERNANCE_PROJECT, c -> one(EntityType.GOVERNANCE_PROJECT, id(t(c, GovernanceTask::getProject))));
        entity("trigger.task.securityCatalog", EntityType.SECURITY_CATALOG,
                c -> one(EntityType.SECURITY_CATALOG, id(t(c, GovernanceTask::getSecurityCatalog))));
        entity("trigger.task.securityControl", EntityType.SECURITY_CONTROL,
                c -> one(EntityType.SECURITY_CONTROL, id(t(c, GovernanceTask::getSecurityControl))));
        entity("trigger.task.securityControlDomain", EntityType.SECURITY_CONTROL_DOMAIN,
                c -> one(EntityType.SECURITY_CONTROL_DOMAIN, id(t(c, GovernanceTask::getSecurityControlDomain))));
        entity("run.createdTasks", EntityType.GOVERNANCE_TASK, c -> many(EntityType.GOVERNANCE_TASK, c.createdTasks()));

        EMAIL_PATHS.put("trigger.assessment.externalInterviewees", c -> {
            Assessment assessment = c.assessment();
            if (assessment == null || assessment.getExternalInterviewees() == null) {
                return List.of();
            }
            return assessment.getExternalInterviewees().stream()
                    .map(ExternalInterviewee::getEmail).filter(e -> e != null && !e.isBlank()).toList();
        });
    }

    private ContextPaths() { }

    public static boolean isKnown(String path) {
        return ENTITY_PATHS.containsKey(path) || EMAIL_PATHS.containsKey(path);
    }

    public static boolean isEmailPath(String path) {
        return EMAIL_PATHS.containsKey(path);
    }

    /** The entity type an entity path yields. */
    public static Optional<EntityType> typeOf(String path) {
        EntityPath entityPath = ENTITY_PATHS.get(path);
        return entityPath == null ? Optional.empty() : Optional.of(entityPath.type());
    }

    public static Collection<String> allPaths() {
        List<String> all = new java.util.ArrayList<>(ENTITY_PATHS.keySet());
        all.addAll(EMAIL_PATHS.keySet());
        return all;
    }

    /** Resolves an entity path; an unknown path or a missing link in the chain yields an empty list. */
    public static List<EntityRef> resolveEntities(String path, ProcessContext context) {
        EntityPath entityPath = ENTITY_PATHS.get(path);
        return entityPath == null ? List.of() : entityPath.resolver().apply(context);
    }

    /** Resolves an e-mail path (external interviewees); an unknown path yields an empty list. */
    public static List<String> resolveEmails(String path, ProcessContext context) {
        Function<ProcessContext, List<String>> resolver = EMAIL_PATHS.get(path);
        return resolver == null ? List.of() : resolver.apply(context);
    }

    private static void entity(String path, EntityType type, Function<ProcessContext, List<EntityRef>> resolver) {
        ENTITY_PATHS.put(path, new EntityPath(type, resolver));
    }

    private static <T> T a(ProcessContext c, Function<Assessment, T> getter) {
        return c.assessment() == null ? null : getter.apply(c.assessment());
    }

    private static <T> T t(ProcessContext c, Function<GovernanceTask, T> getter) {
        return c.task() == null ? null : getter.apply(c.task());
    }

    private static <S, T> T chain(S source, Function<S, T> getter) {
        return source == null ? null : getter.apply(source);
    }

    private static Long id(Object entity) {
        if (entity instanceof Assessment a) return a.getId();
        if (entity instanceof GovernanceTask t) return t.getId();
        if (entity instanceof User u) return u.getId();
        if (entity instanceof OrgUnit o) return o.getId();
        if (entity instanceof com.govinc.catalog.SecurityCatalog c) return c.getId();
        if (entity instanceof com.govinc.catalog.SecurityControl c) return c.getId();
        if (entity instanceof com.govinc.catalog.SecurityControlDomain d) return d.getId();
        if (entity instanceof com.govinc.governance.GovernanceProject p) return p.getId();
        return null;
    }

    private static List<EntityRef> one(EntityType type, Long id) {
        return id == null ? List.of() : List.of(EntityRef.of(type, id));
    }

    private static List<EntityRef> many(EntityType type, Collection<?> entities) {
        if (entities == null) {
            return List.of();
        }
        return entities.stream().map(ContextPaths::id).filter(java.util.Objects::nonNull)
                .map(id -> EntityRef.of(type, id)).distinct().toList();
    }
}
