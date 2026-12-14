package com.govinc.process;

import com.govinc.assessment.Assessment;
import com.govinc.assessment.AssessmentRepository;
import com.govinc.assessment.AssessmentStereotype;
import com.govinc.assessment.AssessmentStereotypeRepository;
import com.govinc.catalog.SecurityCapability;
import com.govinc.catalog.SecurityCapabilityRepository;
import com.govinc.catalog.SecurityCatalog;
import com.govinc.catalog.SecurityCatalogRepository;
import com.govinc.catalog.SecurityControl;
import com.govinc.catalog.SecurityControlDomain;
import com.govinc.catalog.SecurityControlDomainRepository;
import com.govinc.catalog.SecurityControlRepository;
import com.govinc.compliance.ComplianceCheck;
import com.govinc.compliance.ComplianceCheckRepository;
import com.govinc.governance.GovernanceProject;
import com.govinc.governance.GovernanceProjectRepository;
import com.govinc.governance.GovernanceTask;
import com.govinc.governance.GovernanceTaskRepository;
import com.govinc.maturity.MaturityModel;
import com.govinc.maturity.MaturityModelRepository;
import com.govinc.organization.OrgService;
import com.govinc.organization.OrgServiceAssessment;
import com.govinc.organization.OrgServiceAssessmentRepository;
import com.govinc.organization.OrgServiceRepository;
import com.govinc.organization.OrgUnit;
import com.govinc.organization.OrgUnitRepository;
import com.govinc.process.entity.CatalogScope;
import com.govinc.process.entity.ContextPaths;
import com.govinc.process.entity.EntityRef;
import com.govinc.process.entity.EntityResolverRegistry;
import com.govinc.process.entity.EntityType;
import com.govinc.process.entity.ProcessContext;
import com.govinc.user.ExternalInterviewee;
import com.govinc.user.User;
import com.govinc.user.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** CR-006 PE-22: entity references, resolvers per type, catalog membership and context-path resolution. */
class ProcessEntityLayerTest {

    private final SecurityCatalogRepository catalogs = mock(SecurityCatalogRepository.class);
    private final SecurityControlRepository controls = mock(SecurityControlRepository.class);
    private final SecurityControlDomainRepository domains = mock(SecurityControlDomainRepository.class);
    private final SecurityCapabilityRepository capabilities = mock(SecurityCapabilityRepository.class);
    private final MaturityModelRepository maturityModels = mock(MaturityModelRepository.class);
    private final AssessmentStereotypeRepository stereotypes = mock(AssessmentStereotypeRepository.class);
    private final OrgUnitRepository orgUnits = mock(OrgUnitRepository.class);
    private final OrgServiceRepository orgServices = mock(OrgServiceRepository.class);
    private final OrgServiceAssessmentRepository orgServiceAssessments = mock(OrgServiceAssessmentRepository.class);
    private final AssessmentRepository assessments = mock(AssessmentRepository.class);
    private final GovernanceProjectRepository projects = mock(GovernanceProjectRepository.class);
    private final GovernanceTaskRepository tasks = mock(GovernanceTaskRepository.class);
    private final ComplianceCheckRepository complianceChecks = mock(ComplianceCheckRepository.class);
    private final UserRepository users = mock(UserRepository.class);
    private EntityResolverRegistry registry;

    private SecurityCatalog catalog1;
    private SecurityCatalog catalog2;

    @BeforeEach
    void setUp() {
        registry = new EntityResolverRegistry(catalogs, controls, domains, capabilities, maturityModels, stereotypes, orgUnits,
                orgServices, orgServiceAssessments, assessments, projects, tasks, complianceChecks, users);
        catalog1 = catalog(1L, "ISO 27001");
        catalog2 = catalog(2L, "NIST");
    }

    private static SecurityCatalog catalog(Long id, String name) {
        SecurityCatalog catalog = new SecurityCatalog();
        catalog.setId(id);
        catalog.setName(name);
        catalog.setRevision("1.0");
        return catalog;
    }

    private static User user(Long id, String first, String last) {
        User user = new User(first, last, first.toLowerCase() + "@example.com");
        user.setId(id);
        return user;
    }

    // ---------------------------------------------------------------- EntityRef

    @Test
    void entityRefParsesTypedIdsAndRoles() {
        assertThat(EntityRef.parse("SECURITY_CATALOG:12")).contains(new EntityRef(EntityType.SECURITY_CATALOG, "12"));
        assertThat(EntityRef.parse("SECURITY_CATALOG:12").orElseThrow().id()).isEqualTo(12L);
        assertThat(EntityRef.parse("ROLE:INFORMATION_SECURITY_MANAGER").orElseThrow().id()).isNull();
        assertThat(EntityRef.of(EntityType.USER, 5L)).hasToString("USER:5");
        for (String invalid : new String[] {null, "", ":", "USER", "USER:", ":5", "USER:abc", "USER:0", "USER:-3", "UNKNOWN:1", "ROLE:KING",
                "role:ADMIN", "user:5", "trigger.assessment"}) {
            assertThat(EntityRef.parse(invalid)).as(String.valueOf(invalid)).isEmpty();
        }
    }

    // ---------------------------------------------------------------- one resolver per type

    @ParameterizedTest
    @EnumSource(value = EntityType.class, names = "ROLE", mode = EnumSource.Mode.EXCLUDE)
    void everyStoredTypeHasAResolverThatReportsMissingEntities(EntityType type) {
        assertThat(registry.resolver(type)).isNotNull();
        EntityRef ref = EntityRef.of(type, 999L);
        assertThat(registry.exists(ref)).isFalse();
        assertThat(registry.belongsToCatalogs(ref, Set.of(1L))).isFalse();
        assertThat(registry.label(ref)).isEqualTo(ref.toString());
    }

    @Test
    void rolesExistWhenTheyAreKnown() {
        assertThat(registry.exists(new EntityRef(EntityType.ROLE, "ADMIN"))).isTrue();
        assertThat(registry.exists(new EntityRef(EntityType.ROLE, "KING"))).isFalse();
        assertThat(registry.belongsToCatalogs(new EntityRef(EntityType.ROLE, "ADMIN"), Set.of(1L))).isTrue();
        assertThat(registry.label(new EntityRef(EntityType.ROLE, "INFORMATION_SECURITY_MANAGER"))).isEqualTo("Information Security Manager");
    }

    @Test
    void catalogScopedTypesCheckMembership() {
        SecurityControl control = new SecurityControl("Passwords", "d", "AC-1");
        control.setId(10L);
        control.getSecurityCatalogs().add(catalog1);
        when(controls.findById(10L)).thenReturn(Optional.of(control));
        SecurityControlDomain domain = new SecurityControlDomain("Access", "d");
        domain.setId(11L);
        domain.getSecurityControls().add(control);
        when(domains.findById(11L)).thenReturn(Optional.of(domain));
        when(catalogs.findById(1L)).thenReturn(Optional.of(catalog1));
        SecurityCapability capability = new SecurityCapability();
        capability.setId(12L);
        capability.setName("Identity");
        capability.setSecurityCatalog(catalog2);
        when(capabilities.findById(12L)).thenReturn(Optional.of(capability));
        MaturityModel model = new MaturityModel();
        model.setId(13L);
        model.setName("CMMI");
        when(maturityModels.findById(13L)).thenReturn(Optional.of(model));
        AssessmentStereotype stereotype = new AssessmentStereotype();
        stereotype.setId(14L);
        stereotype.setName("Cloud");
        stereotype.setSecurityCatalog(catalog1);
        when(stereotypes.findById(14L)).thenReturn(Optional.of(stereotype));
        ComplianceCheck check = new ComplianceCheck();
        check.setId(15L);
        check.setName("Check");
        check.setSecurityCatalog(catalog1);
        when(complianceChecks.findById(15L)).thenReturn(Optional.of(check));
        Assessment assessment = new Assessment();
        assessment.setId(16L);
        assessment.setName("Q1");
        assessment.setSecurityCatalog(catalog2);
        when(assessments.findById(16L)).thenReturn(Optional.of(assessment));

        Set<Long> only1 = Set.of(1L);
        assertThat(registry.belongsToCatalogs(EntityRef.of(EntityType.SECURITY_CATALOG, 1L), only1)).isTrue();
        assertThat(registry.belongsToCatalogs(EntityRef.of(EntityType.SECURITY_CATALOG, 1L), Set.of(2L))).isFalse();
        assertThat(registry.belongsToCatalogs(EntityRef.of(EntityType.SECURITY_CONTROL, 10L), only1)).isTrue();
        assertThat(registry.belongsToCatalogs(EntityRef.of(EntityType.SECURITY_CONTROL, 10L), Set.of(2L))).isFalse();
        assertThat(registry.belongsToCatalogs(EntityRef.of(EntityType.SECURITY_CONTROL_DOMAIN, 11L), only1)).isTrue();
        assertThat(registry.belongsToCatalogs(EntityRef.of(EntityType.SECURITY_CAPABILITY, 12L), only1)).isFalse();
        assertThat(registry.belongsToCatalogs(EntityRef.of(EntityType.SECURITY_CAPABILITY, 12L), Set.of(2L))).isTrue();
        // a maturity model without catalog relation can never match
        assertThat(registry.exists(EntityRef.of(EntityType.MATURITY_MODEL, 13L))).isTrue();
        assertThat(registry.belongsToCatalogs(EntityRef.of(EntityType.MATURITY_MODEL, 13L), only1)).isFalse();
        assertThat(registry.belongsToCatalogs(EntityRef.of(EntityType.ASSESSMENT_STEREOTYPE, 14L), only1)).isTrue();
        assertThat(registry.belongsToCatalogs(EntityRef.of(EntityType.COMPLIANCE_CHECK, 15L), only1)).isTrue();
        assertThat(registry.belongsToCatalogs(EntityRef.of(EntityType.ASSESSMENT, 16L), only1)).isFalse();
        assertThat(registry.belongsToCatalogs(EntityRef.of(EntityType.ASSESSMENT, 16L), Set.of(2L))).isTrue();
        assertThat(registry.label(EntityRef.of(EntityType.SECURITY_CATALOG, 1L))).isEqualTo("ISO 27001 1.0");
        assertThat(registry.label(EntityRef.of(EntityType.SECURITY_CONTROL, 10L))).isEqualTo("AC-1 Passwords");
    }

    @Test
    void typesWithoutCatalogRelationAlwaysBelongOnceTheyExist() {
        OrgUnit unit = new OrgUnit();
        unit.setId(20L);
        unit.setName("Finance");
        when(orgUnits.findById(20L)).thenReturn(Optional.of(unit));
        OrgService service = new OrgService();
        service.setId(21L);
        service.setName("Payroll");
        when(orgServices.findById(21L)).thenReturn(Optional.of(service));
        OrgServiceAssessment serviceAssessment = new OrgServiceAssessment();
        serviceAssessment.setId(22L);
        serviceAssessment.setOrgService(service);
        when(orgServiceAssessments.findById(22L)).thenReturn(Optional.of(serviceAssessment));
        GovernanceProject project = new GovernanceProject();
        project.setId(23L);
        project.setName("Hardening");
        when(projects.findById(23L)).thenReturn(Optional.of(project));
        when(users.findById(24L)).thenReturn(Optional.of(user(24L, "Ada", "Lovelace")));

        for (EntityRef ref : List.of(EntityRef.of(EntityType.ORG_UNIT, 20L), EntityRef.of(EntityType.ORG_SERVICE, 21L),
                EntityRef.of(EntityType.ORG_SERVICE_ASSESSMENT, 22L), EntityRef.of(EntityType.GOVERNANCE_PROJECT, 23L),
                EntityRef.of(EntityType.USER, 24L))) {
            assertThat(registry.exists(ref)).as(ref.toString()).isTrue();
            assertThat(registry.belongsToCatalogs(ref, Set.of(99L))).as(ref.toString()).isTrue();
        }
        assertThat(registry.label(EntityRef.of(EntityType.USER, 24L))).isEqualTo("Ada Lovelace");
        assertThat(registry.label(EntityRef.of(EntityType.ORG_SERVICE_ASSESSMENT, 22L))).isEqualTo("Payroll");
    }

    @Test
    void aTasksCatalogIsItsOwnThatOfItsAssessmentOrItsControl() {
        Set<Long> only1 = Set.of(1L);
        GovernanceTask own = new GovernanceTask();
        own.setId(30L);
        own.setTitle("own");
        own.setSecurityCatalog(catalog1);
        Assessment assessment = new Assessment();
        assessment.setSecurityCatalog(catalog1);
        GovernanceTask viaAssessment = new GovernanceTask();
        viaAssessment.setId(31L);
        viaAssessment.setTitle("assessment");
        viaAssessment.setAssessment(assessment);
        SecurityControl control = new SecurityControl("c", "d", "C-1");
        control.getSecurityCatalogs().add(catalog1);
        GovernanceTask viaControl = new GovernanceTask();
        viaControl.setId(32L);
        viaControl.setTitle("control");
        viaControl.setSecurityControl(control);
        GovernanceTask other = new GovernanceTask();
        other.setId(33L);
        other.setTitle("other");
        other.setSecurityCatalog(catalog2);
        GovernanceTask none = new GovernanceTask();
        none.setId(34L);
        none.setTitle("none");
        for (GovernanceTask task : List.of(own, viaAssessment, viaControl, other, none)) {
            when(tasks.findById(task.getId())).thenReturn(Optional.of(task));
        }
        assertThat(registry.belongsToCatalogs(EntityRef.of(EntityType.GOVERNANCE_TASK, 30L), only1)).isTrue();
        assertThat(registry.belongsToCatalogs(EntityRef.of(EntityType.GOVERNANCE_TASK, 31L), only1)).isTrue();
        assertThat(registry.belongsToCatalogs(EntityRef.of(EntityType.GOVERNANCE_TASK, 32L), only1)).isTrue();
        assertThat(registry.belongsToCatalogs(EntityRef.of(EntityType.GOVERNANCE_TASK, 33L), only1)).isFalse();
        assertThat(registry.belongsToCatalogs(EntityRef.of(EntityType.GOVERNANCE_TASK, 34L), only1)).isFalse();
        assertThat(CatalogScope.of(none)).isEmpty();
        assertThat(CatalogScope.of((GovernanceTask) null)).isEmpty();
        assertThat(CatalogScope.of(viaControl)).containsExactly(1L);
    }

    // ---------------------------------------------------------------- context paths

    private ProcessContext assessmentContext() {
        User creator = user(1L, "Cora", "Creator");
        User leader = user(2L, "Lea", "Leader");
        User interviewee = user(3L, "Ivo", "Interviewee");
        User assigned = user(4L, "Ann", "Assigned");
        OrgUnit unit = new OrgUnit();
        unit.setId(7L);
        unit.setName("Finance");
        unit.setLeader(leader);
        Assessment assessment = new Assessment();
        assessment.setId(5L);
        assessment.setCreatedBy(creator);
        assessment.setOrgUnit(unit);
        assessment.setSecurityCatalog(catalog1);
        assessment.getInterviewees().add(interviewee);
        assessment.getUsers().add(assigned);
        ExternalInterviewee external = new ExternalInterviewee("external@example.com");
        assessment.getExternalInterviewees().add(external);
        return new ProcessContext(assessment, null, user(9L, "Act", "Or"));
    }

    @Test
    void assessmentPathsResolveToReferences() {
        ProcessContext context = assessmentContext();
        assertThat(ContextPaths.resolveEntities("trigger.assessment", context)).containsExactly(EntityRef.of(EntityType.ASSESSMENT, 5L));
        assertThat(ContextPaths.resolveEntities("trigger.assessment.createdBy", context)).containsExactly(EntityRef.of(EntityType.USER, 1L));
        assertThat(ContextPaths.resolveEntities("trigger.assessment.orgUnit", context)).containsExactly(EntityRef.of(EntityType.ORG_UNIT, 7L));
        assertThat(ContextPaths.resolveEntities("trigger.assessment.orgUnit.leader", context)).containsExactly(EntityRef.of(EntityType.USER, 2L));
        assertThat(ContextPaths.resolveEntities("trigger.assessment.interviewees", context)).containsExactly(EntityRef.of(EntityType.USER, 3L));
        assertThat(ContextPaths.resolveEntities("trigger.assessment.users", context)).containsExactly(EntityRef.of(EntityType.USER, 4L));
        assertThat(ContextPaths.resolveEntities("trigger.assessment.securityCatalog", context)).containsExactly(EntityRef.of(EntityType.SECURITY_CATALOG, 1L));
        assertThat(ContextPaths.resolveEntities("trigger.actor", context)).containsExactly(EntityRef.of(EntityType.USER, 9L));
        assertThat(ContextPaths.resolveEmails("trigger.assessment.externalInterviewees", context)).containsExactly("external@example.com");
    }

    @Test
    void missingLinksUnknownPathsAndMissingContextResolveToNothing() {
        ProcessContext context = assessmentContext();
        assertThat(ContextPaths.resolveEntities("trigger.assessment.closedBy", context)).isEmpty();
        assertThat(ContextPaths.resolveEntities("trigger.task", context)).isEmpty();
        assertThat(ContextPaths.resolveEntities("trigger.task.assessment.createdBy", context)).isEmpty();
        assertThat(ContextPaths.resolveEntities("run.createdTasks", context)).isEmpty();
        assertThat(ContextPaths.resolveEntities("trigger.assessment.password", context)).isEmpty();
        assertThat(ContextPaths.resolveEmails("trigger.assessment.users", context)).isEmpty();
        ProcessContext empty = new ProcessContext(null, null, null);
        for (String path : ContextPaths.allPaths()) {
            assertThat(ContextPaths.isEmailPath(path) ? ContextPaths.resolveEmails(path, empty) : ContextPaths.resolveEntities(path, empty))
                    .as(path).isEmpty();
        }
    }

    @Test
    void taskPathsAndTasksCreatedInTheRun() {
        User assignee = user(1L, "Ann", "Assignee");
        Assessment assessment = new Assessment();
        assessment.setId(5L);
        assessment.setCreatedBy(user(2L, "Cora", "Creator"));
        GovernanceProject project = new GovernanceProject();
        project.setId(8L);
        GovernanceTask task = new GovernanceTask();
        task.setId(6L);
        task.setAssignedUser(assignee);
        task.setAssessment(assessment);
        task.setProject(project);
        task.setSecurityCatalog(catalog2);
        ProcessContext context = new ProcessContext(null, task, null);
        GovernanceTask created = new GovernanceTask();
        created.setId(77L);
        context.createdTasks().add(created);

        assertThat(ContextPaths.resolveEntities("trigger.task", context)).containsExactly(EntityRef.of(EntityType.GOVERNANCE_TASK, 6L));
        assertThat(ContextPaths.resolveEntities("trigger.task.assignedUser", context)).containsExactly(EntityRef.of(EntityType.USER, 1L));
        assertThat(ContextPaths.resolveEntities("trigger.task.assessment", context)).containsExactly(EntityRef.of(EntityType.ASSESSMENT, 5L));
        assertThat(ContextPaths.resolveEntities("trigger.task.assessment.createdBy", context)).containsExactly(EntityRef.of(EntityType.USER, 2L));
        assertThat(ContextPaths.resolveEntities("trigger.task.project", context)).containsExactly(EntityRef.of(EntityType.GOVERNANCE_PROJECT, 8L));
        assertThat(ContextPaths.resolveEntities("trigger.task.securityCatalog", context)).containsExactly(EntityRef.of(EntityType.SECURITY_CATALOG, 2L));
        assertThat(ContextPaths.resolveEntities("run.createdTasks", context)).containsExactly(EntityRef.of(EntityType.GOVERNANCE_TASK, 77L));
    }

    @Test
    void everyPathDeclaresTheTypeItYields() {
        assertThat(ContextPaths.typeOf("trigger.assessment.orgUnit.leader")).contains(EntityType.USER);
        assertThat(ContextPaths.typeOf("run.createdTasks")).contains(EntityType.GOVERNANCE_TASK);
        assertThat(ContextPaths.typeOf("trigger.assessment.externalInterviewees")).isEmpty();
        assertThat(ContextPaths.isKnown("trigger.assessment.externalInterviewees")).isTrue();
        assertThat(ContextPaths.isKnown("trigger.assessment.password")).isFalse();
        assertThat(ContextPaths.allPaths()).allSatisfy(path -> assertThat(ContextPaths.isKnown(path)).isTrue());
    }
}
