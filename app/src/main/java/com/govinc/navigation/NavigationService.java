package com.govinc.navigation;

import com.govinc.authorization.AuthorizationService;
import com.govinc.user.Role;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.stereotype.Component;
import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;

/**
 * Single source of truth for the application navigation (app bar, mobile drawer, command palette,
 * landing page area tiles). Exposed to Thymeleaf as {@code @navigation}.
 *
 * <p>To add a page: add one {@link Entry} to {@link #CATALOG} and the i18n keys
 * {@code nav.item.<id>} and {@code nav.item.<id>.desc} to every messages bundle.</p>
 */
@Component("navigation")
public class NavigationService {

    /** Permission gate per entry; evaluated against {@link AuthorizationService}. */
    public enum Capability {
        CONFIG(AuthorizationService::canAccessConfig),
        SECURITY_FRAMEWORK(AuthorizationService::canAccessSecurityFramework),
        ORGANIZATION(AuthorizationService::canAccessOrganization),
        CREATE_ASSESSMENT(AuthorizationService::canCreateAssessment),
        VIEW_ASSESSMENT_LIST(AuthorizationService::canViewAssessmentList),
        ASSESSMENT_URLS(AuthorizationService::canAccessAssessmentUrls),
        COMPLIANCE(AuthorizationService::canAccessCompliance),
        STATISTICS(AuthorizationService::canAccessStatistics),
        GOVERNANCE(AuthorizationService::canAccessGovernance),
        PROCESSES(AuthorizationService::canAccessProcesses),
        MACROS(AuthorizationService::canManageMacros);

        private final Predicate<AuthorizationService> check;

        Capability(Predicate<AuthorizationService> check) {
            this.check = check;
        }
    }

    private record Entry(String id, String href, String icon, String group, Capability capability) {}

    private record SectionDef(String id, String icon, List<String> matchPrefixes, List<Entry> entries) {}

    public record MenuItem(String id, String labelKey, String descriptionKey, String href, String icon,
                           String sectionLabelKey, boolean active) {}

    public record MenuGroup(String labelKey, List<MenuItem> items) {}

    public record MenuSection(String id, String labelKey, String descriptionKey, String icon, String href,
                              List<MenuGroup> groups, List<MenuItem> items, boolean active) {}

    private static final List<SectionDef> CATALOG = List.of(
            new SectionDef("assessments", "clipboard",
                    List.of("/assessment", "/assessment-urls-list", "/assessment-direct"),
                    List.of(
                            new Entry("assessments.list", "/assessment/list", "list-check", null, Capability.VIEW_ASSESSMENT_LIST),
                            new Entry("assessments.create", "/assessment/create", "plus", null, Capability.CREATE_ASSESSMENT),
                            new Entry("assessments.campaign", "/assessment/create-campaign", "layers", null, Capability.CREATE_ASSESSMENT),
                            new Entry("assessments.urls", "/assessment-urls-list", "link", null, Capability.ASSESSMENT_URLS))),
            new SectionDef("framework", "shield",
                    List.of("/security-control", "/security-catalog", "/security-capability", "/maturitymodel",
                            "/maturityanswer", "/assessment-stereotype", "/security-process", "/macros"),
                    List.of(
                            new Entry("framework.controls", "/security-control/list", "shield", "catalog", Capability.SECURITY_FRAMEWORK),
                            new Entry("framework.catalogs", "/security-catalog/list", "book", "catalog", Capability.SECURITY_FRAMEWORK),
                            new Entry("framework.domains", "/security-control-domain/list", "tag", "catalog", Capability.SECURITY_FRAMEWORK),
                            new Entry("framework.capabilities", "/security-capability/list", "target", "catalog", Capability.SECURITY_FRAMEWORK),
                            new Entry("framework.maturityModels", "/maturitymodel/list", "gauge", "maturity", Capability.SECURITY_FRAMEWORK),
                            new Entry("framework.maturityAnswers", "/maturityanswer/list", "list", "maturity", Capability.SECURITY_FRAMEWORK),
                            new Entry("framework.stereotypes", "/assessment-stereotype/list", "template", "maturity", Capability.SECURITY_FRAMEWORK),
                            new Entry("framework.processes", "/security-process", "sitemap", "processes", Capability.PROCESSES),
                            new Entry("framework.macros", "/macros", "sparkles", "processes", Capability.MACROS))),
            new SectionDef("organization", "building",
                    List.of("/orgunits", "/orgservices", "/orgservice-assessment", "/security-control/orgservice-mapping"),
                    List.of(
                            new Entry("organization.units", "/orgunits/list", "building", null, Capability.ORGANIZATION),
                            new Entry("organization.chart", "/orgunits/tree-view", "sitemap", null, Capability.ORGANIZATION),
                            new Entry("organization.services", "/orgservices/list", "grid", null, Capability.ORGANIZATION),
                            new Entry("organization.serviceAssessments", "/orgservice-assessment/list", "clipboard", null, Capability.ORGANIZATION),
                            new Entry("organization.serviceMapping", "/security-control/orgservice-mapping", "link", null, Capability.ORGANIZATION))),
            new SectionDef("reporting", "chart",
                    List.of("/compliance", "/reporting", "/capability-report", "/statistics"),
                    List.of(
                            new Entry("reporting.complianceCheck", "/compliance/view", "check-circle", "compliance", Capability.COMPLIANCE),
                            new Entry("reporting.complianceList", "/compliance/checks", "list-check", "compliance", Capability.COMPLIANCE),
                            new Entry("reporting.orgUnit", "/reporting/org-unit", "chart", "analysis", Capability.COMPLIANCE),
                            new Entry("reporting.capabilities", "/capability-report/list", "target", "analysis", Capability.COMPLIANCE),
                            new Entry("reporting.compare", "/reporting/compare", "compare", "analysis", Capability.COMPLIANCE),
                            new Entry("reporting.statistics", "/statistics", "pie", "analysis", Capability.STATISTICS))),
            new SectionDef("governance", "compass",
                    List.of("/governance"),
                    List.of(
                            new Entry("governance.deviation", "/governance/deviation-analysis", "activity", null, Capability.GOVERNANCE),
                            new Entry("governance.projects", "/governance/projects", "folder", null, Capability.GOVERNANCE),
                            new Entry("governance.tasks", "/governance/tasks", "list-check", null, Capability.GOVERNANCE))),
            new SectionDef("admin", "sliders",
                    List.of("/config", "/admin", "/users"),
                    List.of(
                            new Entry("admin.users", "/users", "users", "access", Capability.CONFIG),
                            new Entry("admin.auth", "/admin/auth-config", "shield", "access", Capability.CONFIG),
                            new Entry("admin.externalAccess", "/config/external-access", "globe", "access", Capability.CONFIG),
                            new Entry("admin.apiKeys", "/config/api-keys", "key", "access", Capability.CONFIG),
                            new Entry("admin.layout", "/config/layout", "template", "appearance", Capability.CONFIG),
                            new Entry("admin.logo", "/config/image-upload", "image", "appearance", Capability.CONFIG),
                            new Entry("admin.orgDetails", "/config/organisation-details", "building", "appearance", Capability.CONFIG),
                            new Entry("admin.openai", "/config/openai", "sparkles", "ai", Capability.CONFIG),
                            new Entry("admin.aiCache", "/config/ai-cache", "layers", "ai", Capability.CONFIG),
                            new Entry("admin.general", "/config/general", "sliders", "system", Capability.CONFIG),
                            new Entry("admin.database", "/config/database", "database", "system", Capability.CONFIG),
                            new Entry("admin.email", "/config/email", "mail", "system", Capability.CONFIG),
                            new Entry("admin.errorLog", "/config/error-log", "alert", "system", Capability.CONFIG)))
    );

    private static final String REQUEST_CACHE_KEY = NavigationService.class.getName() + ".sections";

    private final AuthorizationService authorizationService;

    public NavigationService(AuthorizationService authorizationService) {
        this.authorizationService = authorizationService;
    }

    /** Sections visible to the current user, with active state for the current request. Cached per request. */
    @SuppressWarnings("unchecked")
    public List<MenuSection> sections() {
        RequestAttributes attrs = RequestContextHolder.getRequestAttributes();
        if (attrs != null) {
            Object cached = attrs.getAttribute(REQUEST_CACHE_KEY, RequestAttributes.SCOPE_REQUEST);
            if (cached != null) return (List<MenuSection>) cached;
        }
        List<MenuSection> result = build(currentPath());
        if (attrs != null) attrs.setAttribute(REQUEST_CACHE_KEY, result, RequestAttributes.SCOPE_REQUEST);
        return result;
    }

    /** Flat list of all visible items, e.g. for the command palette. */
    public List<MenuItem> items() {
        List<MenuItem> all = new ArrayList<>();
        for (MenuSection section : sections()) all.addAll(section.items());
        return all;
    }

    public boolean isHome() {
        return "/".equals(currentPath());
    }

    public Role currentRole() {
        try {
            return authorizationService.getCurrentUserRole();
        } catch (RuntimeException e) {
            return null;
        }
    }

    private List<MenuSection> build(String path) {
        Map<Capability, Boolean> granted = new EnumMap<>(Capability.class);
        String activeHref = bestItemMatch(path);
        String activeSectionId = activeHref == null ? bestSectionMatch(path) : null;

        List<MenuSection> sections = new ArrayList<>();
        for (SectionDef def : CATALOG) {
            String sectionLabelKey = "nav.section." + def.id();
            Map<String, List<MenuItem>> grouped = new LinkedHashMap<>();
            List<MenuItem> items = new ArrayList<>();
            boolean sectionActive = def.id().equals(activeSectionId);
            for (Entry entry : def.entries()) {
                if (!granted.computeIfAbsent(entry.capability(), this::isGranted)) continue;
                boolean active = entry.href().equals(activeHref);
                sectionActive |= active;
                MenuItem item = new MenuItem(entry.id(), "nav.item." + entry.id(), "nav.item." + entry.id() + ".desc",
                        entry.href(), entry.icon(), sectionLabelKey, active);
                items.add(item);
                grouped.computeIfAbsent(entry.group() == null ? "" : entry.group(), g -> new ArrayList<>()).add(item);
            }
            if (items.isEmpty()) continue;
            List<MenuGroup> groups = new ArrayList<>();
            grouped.forEach((group, groupItems) -> groups.add(new MenuGroup(
                    group.isEmpty() ? null : "nav.group." + def.id() + "." + group, List.copyOf(groupItems))));
            sections.add(new MenuSection(def.id(), sectionLabelKey, sectionLabelKey + ".desc", def.icon(),
                    items.get(0).href(), List.copyOf(groups), List.copyOf(items), sectionActive));
        }
        return List.copyOf(sections);
    }

    private boolean isGranted(Capability capability) {
        try {
            return capability.check.test(authorizationService);
        } catch (RuntimeException e) {
            return false;
        }
    }

    private static String bestItemMatch(String path) {
        String best = null;
        for (SectionDef def : CATALOG) {
            for (Entry entry : def.entries()) {
                String href = entry.href();
                if ((path.equals(href) || path.startsWith(href + "/")) && (best == null || href.length() > best.length())) {
                    best = href;
                }
            }
        }
        return best;
    }

    private static String bestSectionMatch(String path) {
        String bestId = null;
        int bestLength = 0;
        for (SectionDef def : CATALOG) {
            for (String prefix : def.matchPrefixes()) {
                if (path.startsWith(prefix) && prefix.length() > bestLength) {
                    bestId = def.id();
                    bestLength = prefix.length();
                }
            }
        }
        return bestId;
    }

    private static String currentPath() {
        RequestAttributes attrs = RequestContextHolder.getRequestAttributes();
        if (attrs instanceof ServletRequestAttributes servletAttrs) {
            HttpServletRequest request = servletAttrs.getRequest();
            String uri = request.getRequestURI();
            String context = request.getContextPath();
            if (uri != null) {
                if (context != null && !context.isEmpty() && uri.startsWith(context)) uri = uri.substring(context.length());
                return uri.isEmpty() ? "/" : uri;
            }
        }
        return "";
    }
}
