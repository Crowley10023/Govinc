package com.govinc.process.definition;

import com.govinc.catalog.SecurityCatalog;
import com.govinc.catalog.SecurityCatalogRepository;
import com.govinc.process.ProcessRequestException;
import com.govinc.process.ProcessRequestException.Kind;
import com.govinc.process.definition.graph.GraphFormatException;
import com.govinc.process.definition.graph.NodeKind;
import com.govinc.process.definition.graph.ProcessGraph;
import com.govinc.process.definition.graph.ProcessGraphCodec;
import com.govinc.process.definition.graph.ProcessGraphValidator;
import com.govinc.process.definition.graph.ValidationIssue;
import com.govinc.process.engine.ProcessRunRepository;
import com.govinc.process.entity.EntityResolverRegistry;
import com.govinc.user.User;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Life cycle of process definitions: create, edit, version, validate, activate and deactivate (CR-006). Editing the
 * graph always happens in a DRAFT version; activating publishes the draft (immutable from then on) and retires the
 * previously active version.
 */
@Service
public class ProcessDefinitionService {

    public static final int MAX_NAME = 200;
    public static final String EMPTY_GRAPH = "{\"schemaVersion\":1,\"nodes\":[],\"edges\":[]}";

    @Autowired
    private ProcessDefinitionRepository definitions;
    @Autowired
    private ProcessDefinitionVersionRepository versions;
    @Autowired
    private ProcessRunRepository runs;
    @Autowired
    private SecurityCatalogRepository catalogs;
    @Autowired
    private ProcessGraphCodec codec;
    @Autowired
    private ProcessGraphValidator validator;
    @Autowired
    private EntityResolverRegistry references;

    // ---------------------------------------------------------------- definitions

    @Transactional
    public ProcessDefinition create(String name, String description, ProcessType type, Set<Long> catalogIds, User actor) {
        if (type == null) {
            throw new ProcessRequestException(Kind.INVALID, "process.error.typeRequired");
        }
        String trimmed = checkName(name, type, null);
        ProcessDefinition definition = new ProcessDefinition();
        definition.setName(trimmed);
        definition.setDescription(blankToNull(description, 2000));
        definition.setType(type);
        definition.setCatalogs(loadCatalogs(type, catalogIds));
        definition.setCreatedBy(actor);
        definition.setCreatedAt(LocalDateTime.now());
        definition = definitions.save(definition);
        newDraft(definition, EMPTY_GRAPH, actor);
        return definition;
    }

    /** Name and description always; the assigned catalogs only while the process is not active. */
    @Transactional
    public ProcessDefinition update(Long id, String name, String description, Set<Long> catalogIds, User actor) {
        ProcessDefinition definition = find(id);
        definition.setName(checkName(name, definition.getType(), definition.getId()));
        definition.setDescription(blankToNull(description, 2000));
        if (catalogIds != null) {
            Set<Long> current = definition.getCatalogs().stream().map(SecurityCatalog::getId).collect(Collectors.toSet());
            if (!current.equals(catalogIds)) {
                if (definition.getState() == ProcessState.ACTIVE) {
                    throw new ProcessRequestException(Kind.CONFLICT, "process.error.catalogsLocked");
                }
                definition.setCatalogs(loadCatalogs(definition.getType(), catalogIds));
            }
        }
        definition.setModifiedBy(actor);
        definition.setModifiedAt(LocalDateTime.now());
        return definitions.save(definition);
    }

    /** Only a process that never ran can be deleted; others are deactivated and keep their run log. */
    @Transactional
    public void delete(Long id) {
        ProcessDefinition definition = find(id);
        if (definition.getState() == ProcessState.ACTIVE) {
            throw new ProcessRequestException(Kind.CONFLICT, "process.error.deleteActive");
        }
        if (runs.countByDefinitionId(id) > 0) {
            throw new ProcessRequestException(Kind.CONFLICT, "process.error.hasRuns");
        }
        versions.deleteAll(versions.findByDefinitionIdOrderByVersionNumberDesc(id));
        definitions.delete(definition);
    }

    public ProcessDefinition find(Long id) {
        return definitions.findById(id).orElseThrow(() -> new ProcessRequestException(Kind.NOT_FOUND, "process.error.notFound"));
    }

    // ---------------------------------------------------------------- versions and the graph

    /** The version the editor works on: the open draft, else the newest version. */
    public Optional<ProcessDefinitionVersion> workingVersion(Long definitionId) {
        List<ProcessDefinitionVersion> all = versions.findByDefinitionIdOrderByVersionNumberDesc(definitionId);
        return all.stream().filter(ProcessDefinitionVersion::isEditable).findFirst().or(() -> all.stream().findFirst());
    }

    /** Stores the graph in the draft (creating a draft from the newest version when there is none). Invalid graphs can be saved. */
    @Transactional
    public ProcessDefinitionVersion saveGraph(Long id, String graphJson, User actor) {
        ProcessDefinition definition = find(id);
        ProcessGraph parsed = codec.parse(graphJson);
        ProcessDefinitionVersion draft = versions.findByDefinitionIdOrderByVersionNumberDesc(id).stream()
                .filter(ProcessDefinitionVersion::isEditable).findFirst().orElseGet(() -> newDraft(definition, EMPTY_GRAPH, actor));
        draft.setGraph(codec.toJson(parsed), parsed.schemaVersion());
        touch(definition, actor);
        return versions.save(draft);
    }

    /** Starts editing a published process: a new draft that starts as a copy of the newest version. */
    @Transactional
    public ProcessDefinitionVersion startDraft(Long id, User actor) {
        ProcessDefinition definition = find(id);
        List<ProcessDefinitionVersion> all = versions.findByDefinitionIdOrderByVersionNumberDesc(id);
        Optional<ProcessDefinitionVersion> open = all.stream().filter(ProcessDefinitionVersion::isEditable).findFirst();
        if (open.isPresent()) {
            return open.get();
        }
        String graph = all.isEmpty() ? EMPTY_GRAPH : all.get(0).getGraphJson();
        touch(definition, actor);
        return newDraft(definition, graph, actor);
    }

    // ---------------------------------------------------------------- validation, activation

    /** Findings for the working version; an unreadable graph is reported as a single finding. */
    @Transactional(readOnly = true)
    public List<ValidationIssue> validate(Long id) {
        ProcessDefinition definition = find(id);
        ProcessDefinitionVersion version = workingVersion(id)
                .orElseThrow(() -> new ProcessRequestException(Kind.NOT_FOUND, "process.error.noVersion"));
        return validate(definition, version);
    }

    private List<ValidationIssue> validate(ProcessDefinition definition, ProcessDefinitionVersion version) {
        Set<Long> catalogIds = definition.getCatalogs().stream().map(SecurityCatalog::getId).collect(Collectors.toSet());
        try {
            return validator.validate(codec.parse(version.getGraphJson()), definition.getType(), catalogIds, references);
        } catch (GraphFormatException e) {
            return List.of(new ValidationIssue(e.messageKey(), null, e.args()));
        }
    }

    /** Thrown by {@link #activate} when the definition is not valid; the findings are attached. */
    public static class InvalidDefinitionException extends RuntimeException {
        private final transient List<ValidationIssue> issues;

        public InvalidDefinitionException(List<ValidationIssue> issues) {
            super("process.error.activateInvalid");
            this.issues = List.copyOf(issues);
        }

        public List<ValidationIssue> issues() { return issues; }
    }

    /** Publishes the draft: it becomes ACTIVE, owned by {@code actor}; the previously active version is retired. */
    @Transactional
    public ProcessDefinitionVersion activate(Long id, User actor) {
        ProcessDefinition definition = find(id);
        ProcessDefinitionVersion draft = versions.findByDefinitionIdOrderByVersionNumberDesc(id).stream()
                .filter(ProcessDefinitionVersion::isEditable).findFirst()
                .orElseThrow(() -> new ProcessRequestException(Kind.CONFLICT, "process.error.noDraft"));
        List<ValidationIssue> issues = validate(definition, draft);
        if (!issues.isEmpty()) {
            throw new InvalidDefinitionException(new ArrayList<>(issues));
        }
        versions.findByDefinitionIdOrderByVersionNumberDesc(id).stream().filter(v -> v.getState() == ProcessState.ACTIVE).forEach(v -> {
            v.setState(ProcessState.INACTIVE);
            versions.save(v);
        });
        LocalDateTime now = LocalDateTime.now();
        draft.setState(ProcessState.ACTIVE);
        draft.setActivatedBy(actor);
        draft.setActivatedAt(now);
        definition.setState(ProcessState.ACTIVE);
        definition.setActivatedBy(actor);
        definition.setActivatedAt(now);
        touch(definition, actor);
        return versions.save(draft);
    }

    /** Stops the process: no new runs start; runs that wait for an approval keep waiting. */
    @Transactional
    public void deactivate(Long id, User actor) {
        ProcessDefinition definition = find(id);
        if (definition.getState() != ProcessState.ACTIVE) {
            throw new ProcessRequestException(Kind.CONFLICT, "process.error.notActive");
        }
        versions.findByDefinitionIdOrderByVersionNumberDesc(id).stream().filter(v -> v.getState() == ProcessState.ACTIVE).forEach(v -> {
            v.setState(ProcessState.INACTIVE);
            versions.save(v);
        });
        definition.setState(ProcessState.INACTIVE);
        touch(definition, actor);
        definitions.save(definition);
    }

    // ---------------------------------------------------------------- helpers

    /**
     * CR-007 D7: the MANUAL trigger was removed. ACTIVE versions that still use it are set INACTIVE (their definition
     * too) so that nothing silently stays "active" that can no longer start.
     *
     * @return the names of the deactivated definitions
     */
    @Transactional
    public List<String> deactivateManualTriggerDefinitions() {
        List<String> names = new ArrayList<>();
        for (ProcessDefinitionVersion version : versions.findByState(ProcessState.ACTIVE)) {
            if (!usesManualTrigger(version)) {
                continue;
            }
            ProcessDefinition definition = version.getDefinition();
            version.setState(ProcessState.INACTIVE);
            versions.save(version);
            if (definition.getState() == ProcessState.ACTIVE) {
                definition.setState(ProcessState.INACTIVE);
                definition.setModifiedAt(LocalDateTime.now());
                definitions.save(definition);
            }
            names.add(definition.getName());
        }
        return names;
    }

    private boolean usesManualTrigger(ProcessDefinitionVersion version) {
        try {
            return codec.parse(version.getGraphJson()).nodesOfKind(NodeKind.TRIGGER).stream()
                    .anyMatch(trigger -> "MANUAL".equals(trigger.text("event")));
        } catch (GraphFormatException e) {
            return false;
        }
    }

    private ProcessDefinitionVersion newDraft(ProcessDefinition definition, String graphJson, User actor) {
        int next = versions.findByDefinitionIdOrderByVersionNumberDesc(definition.getId()).stream()
                .mapToInt(ProcessDefinitionVersion::getVersionNumber).max().orElse(0) + 1;
        ProcessDefinitionVersion version = new ProcessDefinitionVersion();
        version.setDefinition(definition);
        version.setVersionNumber(next);
        version.setGraph(graphJson, ProcessGraph.CURRENT_SCHEMA_VERSION);
        version.setCreatedBy(actor);
        version.setCreatedAt(LocalDateTime.now());
        return versions.save(version);
    }

    private void touch(ProcessDefinition definition, User actor) {
        definition.setModifiedBy(actor);
        definition.setModifiedAt(LocalDateTime.now());
        definitions.save(definition);
    }

    private String checkName(String name, ProcessType type, Long ownId) {
        String trimmed = name == null ? "" : name.trim();
        if (trimmed.isEmpty()) {
            throw new ProcessRequestException(Kind.INVALID, "process.error.nameRequired");
        }
        if (trimmed.length() > MAX_NAME) {
            throw new ProcessRequestException(Kind.INVALID, "process.error.nameTooLong", String.valueOf(MAX_NAME));
        }
        definitions.findByTypeAndNameIgnoreCase(type, trimmed).filter(d -> !d.getId().equals(ownId)).ifPresent(d -> {
            throw new ProcessRequestException(Kind.CONFLICT, "process.error.nameTaken");
        });
        return trimmed;
    }

    private Set<SecurityCatalog> loadCatalogs(ProcessType type, Set<Long> catalogIds) {
        Set<Long> ids = catalogIds == null ? Set.of() : catalogIds;
        if (type == ProcessType.GENERAL) {
            if (!ids.isEmpty()) {
                throw new ProcessRequestException(Kind.INVALID, "process.error.catalogsNotAllowed");
            }
            return new java.util.HashSet<>();
        }
        if (ids.isEmpty()) {
            throw new ProcessRequestException(Kind.INVALID, "process.error.catalogsRequired");
        }
        List<SecurityCatalog> found = catalogs.findAllById(ids);
        if (found.size() != ids.size()) {
            throw new ProcessRequestException(Kind.INVALID, "process.error.catalogMissing");
        }
        return new java.util.HashSet<>(found);
    }

    private static String blankToNull(String value, int max) {
        if (value == null || value.isBlank()) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.length() > max ? trimmed.substring(0, max) : trimmed;
    }
}
