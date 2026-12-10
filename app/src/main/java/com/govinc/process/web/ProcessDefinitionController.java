package com.govinc.process.web;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.govinc.catalog.SecurityCatalog;
import com.govinc.process.ProcessFeatureService;
import com.govinc.process.ProcessRequestException;
import com.govinc.process.ProcessRequestException.Kind;
import com.govinc.process.definition.ProcessDefinition;
import com.govinc.process.definition.ProcessDefinitionRepository;
import com.govinc.process.definition.ProcessDefinitionService;
import com.govinc.process.definition.ProcessDefinitionVersion;
import com.govinc.process.definition.ProcessDefinitionVersionRepository;
import com.govinc.process.definition.ProcessState;
import com.govinc.process.definition.ProcessType;
import com.govinc.process.definition.graph.ProcessGraphCodec;
import com.govinc.process.engine.ProcessEngine;
import com.govinc.process.engine.ProcessExecutor;
import com.govinc.process.engine.ProcessRun;
import com.govinc.process.engine.ProcessRunRepository;
import com.govinc.process.engine.ProcessSimulator;
import com.govinc.process.engine.ProcessTriggerService;
import com.govinc.process.engine.TriggerInfo;
import com.govinc.user.User;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * {@code /api/process-definitions}: create, edit, version, validate, simulate, activate and run security processes.
 * ADMIN and ISM only (URL security plus {@link ProcessApiSupport#requireManager()}); CSRF applies to every mutation.
 */
@RestController
@RequestMapping("/api/process-definitions")
public class ProcessDefinitionController {

    @Autowired
    private ProcessApiSupport support;
    @Autowired
    private ProcessDefinitionService service;
    @Autowired
    private ProcessDefinitionRepository definitions;
    @Autowired
    private ProcessDefinitionVersionRepository versions;
    @Autowired
    private ProcessRunRepository runs;
    @Autowired
    private ProcessGraphCodec codec;
    @Autowired
    private ProcessSimulator simulator;
    @Autowired
    private ProcessTriggerService triggerService;
    @Autowired
    private ProcessEngine engine;
    @Autowired
    private ProcessExecutor executor;
    @Autowired
    private ProcessFeatureService feature;
    @Autowired
    private ObjectMapper mapper;

    // ---------------------------------------------------------------- read

    @GetMapping(produces = MediaType.APPLICATION_JSON_VALUE)
    public List<Map<String, Object>> list() {
        support.requireManager();
        return definitions.findAll().stream().sorted(Comparator.comparing(d -> d.getName().toLowerCase()))
                .map(this::summary).toList();
    }

    @GetMapping(value = "/{id}", produces = MediaType.APPLICATION_JSON_VALUE)
    public Map<String, Object> get(@PathVariable Long id) {
        support.requireManager();
        return detail(service.find(id));
    }

    // ---------------------------------------------------------------- create, edit, delete

    @PostMapping(consumes = MediaType.APPLICATION_JSON_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<Map<String, Object>> create(@RequestBody Map<String, Object> body) {
        User user = support.requireManager();
        ProcessType type = enumValue(ProcessType.class, body.get("type"));
        ProcessDefinition created = service.create(text(body, "name"), text(body, "description"), type, ids(body.get("catalogIds")), user);
        return ResponseEntity.status(HttpStatus.CREATED).body(detail(created));
    }

    @PutMapping(value = "/{id}", consumes = MediaType.APPLICATION_JSON_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
    public Map<String, Object> update(@PathVariable Long id, @RequestBody Map<String, Object> body) {
        User user = support.requireManager();
        Set<Long> catalogIds = body.containsKey("catalogIds") ? ids(body.get("catalogIds")) : null;
        return detail(service.update(id, text(body, "name"), text(body, "description"), catalogIds, user));
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Void> delete(@PathVariable Long id) {
        support.requireManager();
        service.delete(id);
        return ResponseEntity.noContent().build();
    }

    // ---------------------------------------------------------------- graph, draft, validation

    /** Body is the graph JSON itself; it is stored in the draft even when it is not (yet) valid. */
    @PutMapping(value = "/{id}/graph", consumes = MediaType.APPLICATION_JSON_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
    public Map<String, Object> saveGraph(@PathVariable Long id, @RequestBody String graph) {
        User user = support.requireManager();
        service.saveGraph(id, graph, user);
        Map<String, Object> result = detail(service.find(id));
        result.put("issues", support.issues(service.validate(id)));
        return result;
    }

    @PostMapping(value = "/{id}/draft", produces = MediaType.APPLICATION_JSON_VALUE)
    public Map<String, Object> startDraft(@PathVariable Long id) {
        User user = support.requireManager();
        service.startDraft(id, user);
        return detail(service.find(id));
    }

    @PostMapping(value = "/{id}/validate", produces = MediaType.APPLICATION_JSON_VALUE)
    public Map<String, Object> validate(@PathVariable Long id) {
        support.requireManager();
        List<Map<String, Object>> issues = support.issues(service.validate(id));
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("valid", issues.isEmpty());
        result.put("issues", issues);
        return result;
    }

    // ---------------------------------------------------------------- activation

    @PostMapping(value = "/{id}/activate", produces = MediaType.APPLICATION_JSON_VALUE)
    public Map<String, Object> activate(@PathVariable Long id) {
        User user = support.requireManager();
        service.activate(id, user);
        return detail(service.find(id));
    }

    @PostMapping(value = "/{id}/deactivate", produces = MediaType.APPLICATION_JSON_VALUE)
    public Map<String, Object> deactivate(@PathVariable Long id) {
        User user = support.requireManager();
        service.deactivate(id, user);
        return detail(service.find(id));
    }

    // ---------------------------------------------------------------- dry run and manual run

    /** S8: simulates the working version on an existing assessment or task; nothing is written, sent or created. */
    @PostMapping(value = "/{id}/dry-run", consumes = MediaType.APPLICATION_JSON_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
    public Map<String, Object> dryRun(@PathVariable Long id, @RequestBody Map<String, Object> body) {
        User user = support.requireManager();
        ProcessDefinition definition = service.find(id);
        ProcessDefinitionVersion version = service.workingVersion(id)
                .orElseThrow(() -> new ProcessRequestException(Kind.NOT_FOUND, "process.error.noVersion"));
        com.govinc.process.definition.graph.ProcessGraph graph = codec.parse(version.getGraphJson());
        ProcessSimulator.Report report = simulator.simulate(graph, definition.getName(), user,
                entityType(body), longValue(body.get("entityId")), user, Boolean.TRUE.equals(body.get("callAi")))
                .orElseThrow(() -> new ProcessRequestException(Kind.NOT_FOUND, "process.error.entityNotFound"));
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("result", report.result().name());
        result.put("error", report.error());
        result.put("steps", report.steps().stream().map(step -> {
            Map<String, Object> json = new LinkedHashMap<>();
            json.put("nodeId", step.nodeId());
            json.put("kind", step.kind());
            json.put("status", step.status().name());
            json.put("description", step.description());
            json.put("error", step.error());
            json.put("rationale", step.rationale());
            return json;
        }).toList());
        return result;
    }

    /** "Run process...": starts an ACTIVE process with a MANUAL trigger on an entity; the run executes in the background. */
    @PostMapping(value = "/{id}/run", consumes = MediaType.APPLICATION_JSON_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<Map<String, Object>> run(@PathVariable Long id, @RequestBody Map<String, Object> body) {
        User user = support.requireManager();
        service.find(id);
        if (!feature.isAcceptingRuns()) {
            throw new ProcessRequestException(Kind.CONFLICT, "process.error.stopped");
        }
        ProcessDefinitionVersion version = versions.findFirstByDefinitionIdAndStateOrderByVersionNumberDesc(id, ProcessState.ACTIVE)
                .orElseThrow(() -> new ProcessRequestException(Kind.CONFLICT, "process.error.notActive"));
        ProcessRun run = triggerService.createManualRun(version, entityType(body), requiredId(body), user.getId());
        Long runId = run.getId();
        executor.execute(() -> engine.execute(runId));
        return ResponseEntity.status(HttpStatus.ACCEPTED).body(Map.of("runId", runId));
    }

    // ---------------------------------------------------------------- JSON shapes

    private Map<String, Object> summary(ProcessDefinition definition) {
        Map<String, Object> json = base(definition);
        List<ProcessDefinitionVersion> all = versions.findByDefinitionIdOrderByVersionNumberDesc(definition.getId());
        json.put("activeVersion", all.stream().filter(v -> v.getState() == ProcessState.ACTIVE).map(ProcessDefinitionVersion::getVersionNumber).findFirst().orElse(null));
        json.put("latestVersion", all.stream().map(ProcessDefinitionVersion::getVersionNumber).findFirst().orElse(null));
        json.put("hasDraft", all.stream().anyMatch(ProcessDefinitionVersion::isEditable));
        json.put("lastRun", runs.findFirstByDefinitionIdOrderByStartedAtDesc(definition.getId()).map(run -> {
            Map<String, Object> last = new LinkedHashMap<>();
            last.put("id", run.getId());
            last.put("status", run.getStatus().name());
            last.put("startedAt", run.getStartedAt());
            return last;
        }).orElse(null));
        return json;
    }

    private Map<String, Object> detail(ProcessDefinition definition) {
        Map<String, Object> json = base(definition);
        json.put("versions", versions.findByDefinitionIdOrderByVersionNumberDesc(definition.getId()).stream().map(v -> {
            Map<String, Object> version = new LinkedHashMap<>();
            version.put("id", v.getId());
            version.put("versionNumber", v.getVersionNumber());
            version.put("state", v.getState().name());
            version.put("createdAt", v.getCreatedAt());
            version.put("activatedAt", v.getActivatedAt());
            version.put("activatedBy", v.getActivatedBy() == null ? null : name(v.getActivatedBy()));
            return version;
        }).toList());
        json.put("working", service.workingVersion(definition.getId()).map(v -> {
            Map<String, Object> working = new LinkedHashMap<>();
            working.put("versionId", v.getId());
            working.put("versionNumber", v.getVersionNumber());
            working.put("state", v.getState().name());
            working.put("editable", v.isEditable());
            working.put("graph", graphJson(v.getGraphJson()));
            return working;
        }).orElse(null));
        return json;
    }

    private Map<String, Object> base(ProcessDefinition definition) {
        Map<String, Object> json = new LinkedHashMap<>();
        json.put("id", definition.getId());
        json.put("name", definition.getName());
        json.put("description", definition.getDescription());
        json.put("type", definition.getType().name());
        json.put("state", definition.getState().name());
        json.put("catalogs", definition.getCatalogs().stream().sorted(Comparator.comparing(c -> String.valueOf(c.getName())))
                .map(c -> Map.of("id", c.getId(), "name", String.valueOf(c.getName()))).toList());
        json.put("createdAt", definition.getCreatedAt());
        json.put("modifiedAt", definition.getModifiedAt());
        json.put("activatedAt", definition.getActivatedAt());
        return json;
    }

    private JsonNode graphJson(String graph) {
        try {
            return mapper.readTree(graph);
        } catch (Exception e) {
            return null;
        }
    }

    private static String name(User user) {
        return ((user.getFirstName() == null ? "" : user.getFirstName()) + " " + (user.getLastName() == null ? "" : user.getLastName())).trim();
    }

    // ---------------------------------------------------------------- request parsing

    private static String text(Map<String, Object> body, String key) {
        return body.get(key) instanceof String s ? s : null;
    }

    private static <E extends Enum<E>> E enumValue(Class<E> type, Object value) {
        if (value instanceof String s) {
            try {
                return Enum.valueOf(type, s);
            } catch (IllegalArgumentException ignored) {
                // falls through to null
            }
        }
        return null;
    }

    private static Set<Long> ids(Object value) {
        if (!(value instanceof List<?> list)) {
            return Set.of();
        }
        return list.stream().map(ProcessDefinitionController::longValue).filter(java.util.Objects::nonNull).collect(Collectors.toSet());
    }

    private static Long longValue(Object value) {
        if (value instanceof Number n) {
            return n.longValue();
        }
        if (value instanceof String s) {
            try {
                return Long.valueOf(s.trim());
            } catch (NumberFormatException ignored) {
                return null;
            }
        }
        return null;
    }

    private static Long requiredId(Map<String, Object> body) {
        Long id = longValue(body.get("entityId"));
        if (id == null) {
            throw new ProcessRequestException(Kind.NOT_FOUND, "process.error.entityNotFound");
        }
        return id;
    }

    private static String entityType(Map<String, Object> body) {
        String type = text(body, "entityType");
        if (!TriggerInfo.ASSESSMENT.equals(type) && !TriggerInfo.GOVERNANCE_TASK.equals(type)) {
            throw new ProcessRequestException(Kind.INVALID, "process.error.entityType");
        }
        return type;
    }
}
