package com.govinc.macro.service;

import com.govinc.assessment.Assessment;
import com.govinc.assessment.AssessmentRepository;
import com.govinc.catalog.SecurityCatalog;
import com.govinc.catalog.SecurityCatalogRepository;
import com.govinc.compliance.ComplianceCheckRepository;
import com.govinc.macro.step.MacroLookup;
import com.govinc.organization.OrgService;
import com.govinc.organization.OrgServiceRepository;
import com.govinc.organization.OrgUnit;
import com.govinc.organization.OrgUnitRepository;
import com.govinc.user.User;
import com.govinc.user.UserRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.function.Function;

/** Existence, label and search of the entities a macro refers to (the pickers of the editor and the wizard). */
@Service
public class MacroLookupService {

    public static final int DEFAULT_LIMIT = 50;
    public static final int MAX_LIMIT = 500;

    /** A pickable entity; {@code parentId} is set for organisation units, {@code detail} for users (e-mail). */
    public record Option(Long id, String label, Long parentId, String detail) { }

    @Autowired
    private SecurityCatalogRepository catalogs;
    @Autowired
    private OrgUnitRepository orgUnits;
    @Autowired
    private ComplianceCheckRepository complianceChecks;
    @Autowired
    private AssessmentRepository assessments;
    @Autowired
    private OrgServiceRepository orgServices;
    @Autowired
    private UserRepository users;

    @Transactional(readOnly = true)
    public boolean exists(MacroLookup lookup, Long id) {
        if (id == null) {
            return false;
        }
        return switch (lookup) {
            case CATALOG -> catalogs.existsById(id);
            case ORG_UNIT -> orgUnits.existsById(id);
            case COMPLIANCE_CHECK -> complianceChecks.existsById(id);
            case PREDECESSOR -> assessments.existsById(id);
            case ORG_SERVICE -> orgServices.existsById(id);
            case USER -> users.existsById(id);
        };
    }

    @Transactional(readOnly = true)
    public Optional<String> label(MacroLookup lookup, Long id) {
        if (id == null) {
            return Optional.empty();
        }
        return switch (lookup) {
            case CATALOG -> catalogs.findById(id).map(SecurityCatalog::getName);
            case ORG_UNIT -> orgUnits.findById(id).map(OrgUnit::getName);
            case COMPLIANCE_CHECK -> complianceChecks.findById(id).map(c -> c.getName());
            case PREDECESSOR -> assessments.findById(id).map(Assessment::getName);
            case ORG_SERVICE -> orgServices.findById(id).map(OrgService::getName);
            case USER -> users.findById(id).map(MacroLookupService::displayName);
        };
    }

    /**
     * Entities whose label contains {@code query} (case-insensitive), sorted by label and capped. Compliance checks need
     * {@code catalogId}, predecessors need {@code catalogId} and {@code orgUnitId} (as in the create form); without
     * them the list is empty.
     */
    @Transactional(readOnly = true)
    public List<Option> search(MacroLookup lookup, String query, Long catalogId, Long orgUnitId, int limit) {
        int max = Math.max(1, Math.min(limit, MAX_LIMIT));
        String needle = query == null ? "" : query.trim().toLowerCase(Locale.ROOT);
        List<Option> all = switch (lookup) {
            case CATALOG -> catalogs.findAll().stream().map(c -> new Option(c.getId(), c.getName(), null, null)).toList();
            case ORG_UNIT -> orgUnits.findAll().stream()
                    .map(o -> new Option(o.getId(), o.getName(), o.getParent() == null ? null : o.getParent().getId(), null)).toList();
            case COMPLIANCE_CHECK -> catalogId == null ? List.of() : complianceChecks.findBySecurityCatalogId(catalogId).stream()
                    .map(c -> new Option(c.getId(), c.getName(), null, null)).toList();
            case PREDECESSOR -> catalogId == null || orgUnitId == null ? List.of()
                    : assessments.findBySecurityCatalogIdAndOrgUnitId(catalogId, orgUnitId).stream()
                    .map(a -> new Option(a.getId(), a.getName(), null, a.getCreationDate() == null ? null : a.getCreationDate().toString())).toList();
            case ORG_SERVICE -> orgServices.findAll().stream().map(s -> new Option(s.getId(), s.getName(), null, null)).toList();
            case USER -> users.findAll().stream().map(u -> new Option(u.getId(), displayName(u), null, u.getEmail())).toList();
        };
        Function<Option, String> sortKey = o -> o.label() == null ? "" : o.label().toLowerCase(Locale.ROOT);
        return all.stream()
                .filter(o -> needle.isEmpty() || sortKey.apply(o).contains(needle)
                        || (o.detail() != null && o.detail().toLowerCase(Locale.ROOT).contains(needle)))
                .sorted(Comparator.comparing(sortKey))
                .limit(max)
                .toList();
    }

    /** Creates an organizational unit (optionally below {@code parentId}) and returns it as a picker option. */
    @Transactional
    public Option createOrgUnit(String name, Long parentId) {
        String trimmed = name == null ? "" : name.trim();
        if (trimmed.isEmpty() || trimmed.length() > 255 || trimmed.chars().anyMatch(Character::isISOControl)) {
            throw new MacroRequestException(MacroRequestException.Kind.INVALID, "macro.error.orgUnitNameInvalid");
        }
        OrgUnit parent = null;
        if (parentId != null) {
            parent = orgUnits.findById(parentId)
                    .orElseThrow(() -> new MacroRequestException(MacroRequestException.Kind.NOT_FOUND, "macro.error.notFound"));
        }
        OrgUnit saved = orgUnits.save(new OrgUnit(trimmed, parent, null));
        return new Option(saved.getId(), saved.getName(), parent == null ? null : parent.getId(), null);
    }

    public static String displayName(User user) {
        String first = user.getFirstName() == null ? "" : user.getFirstName();
        String last = user.getLastName() == null ? "" : user.getLastName();
        return (first + " " + last).trim();
    }
}
