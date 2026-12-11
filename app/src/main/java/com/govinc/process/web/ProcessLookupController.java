package com.govinc.process.web;

import com.govinc.assessment.AssessmentStatus;
import com.govinc.governance.TaskStatus;
import com.govinc.process.ProcessRequestException;
import com.govinc.process.ProcessRequestException.Kind;
import com.govinc.process.definition.graph.ActionType;
import com.govinc.process.definition.graph.ConditionField;
import com.govinc.process.definition.graph.ConditionOperator;
import com.govinc.process.definition.graph.ExecutionMode;
import com.govinc.process.definition.graph.NodeKind;
import com.govinc.process.definition.graph.ProcessGraphCodec;
import com.govinc.process.definition.graph.ProcessGraphValidator;
import com.govinc.process.definition.graph.TemplateSyntax;
import com.govinc.process.definition.graph.TriggerEvent;
import com.govinc.process.entity.ContextPaths;
import com.govinc.process.entity.EntityResolverRegistry;
import com.govinc.process.entity.EntityType;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * {@code /api/process-lookups}: everything the editor needs to offer choices - triggers, actions, status lists built from
 * the enums (so a status added later appears automatically) with translated labels, condition fields, placeholders,
 * context paths and an entity search per type.
 */
@RestController
@RequestMapping("/api/process-lookups")
public class ProcessLookupController {

    @Autowired
    private ProcessApiSupport support;
    @Autowired
    private EntityResolverRegistry references;
    @Autowired
    private com.govinc.process.ProcessFeatureService feature;

    @GetMapping(value = "/meta", produces = MediaType.APPLICATION_JSON_VALUE)
    public Map<String, Object> meta() {
        support.requireManager();
        Map<String, Object> json = new LinkedHashMap<>();
        json.put("nodeKinds", Arrays.stream(NodeKind.values()).map(k -> option(k.name(), "process.node." + k.name())).toList());
        json.put("triggers", Arrays.stream(TriggerEvent.values()).filter(TriggerEvent::isSelectable).map(this::trigger).toList());
        json.put("actions", Arrays.stream(ActionType.values()).map(a -> option(a.name(), "process.action." + a.name())).toList());
        json.put("executionModes", Arrays.stream(ExecutionMode.values()).map(m -> option(m.name(), "process.mode." + m.name())).toList());
        json.put("assessmentStatuses", Arrays.stream(AssessmentStatus.values()).map(s -> option(s.name(), "assessment.status." + s.name())).toList());
        json.put("taskStatuses", Arrays.stream(TaskStatus.values()).map(s -> option(s.name(), "task.status." + s.name())).toList());
        json.put("protectionLevels", Arrays.stream(com.govinc.assessment.ProtectionLevel.values()).map(l -> option(l.name(), "cia.level." + l.name())).toList());
        json.put("conditionOperators", Arrays.stream(ConditionOperator.values()).map(o -> option(o.name(), "process.operator." + o.name())).toList());
        json.put("conditionFields", Arrays.stream(ConditionField.values()).map(this::field).toList());
        json.put("placeholders", TemplateSyntax.PLACEHOLDERS.stream().sorted().toList());
        json.put("contextPaths", ContextPaths.allPaths().stream().sorted().map(this::path).toList());
        json.put("aiContextParts", ProcessGraphValidator.AI_CONTEXT_PARTS.stream().sorted().map(p -> option(p, "process.aiContext." + p)).toList());
        json.put("entityTypes", Arrays.stream(EntityType.values()).map(t -> option(t.name(), "process.entity." + t.name())).toList());
        json.put("limits", Map.of("maxNodes", ProcessGraphCodec.MAX_NODES, "maxEdges", ProcessGraphCodec.MAX_EDGES,
                "maxBytes", ProcessGraphCodec.MAX_BYTES, "maxRecipients", ProcessGraphValidator.MAX_RECIPIENTS));
        json.put("killSwitch", feature.isKillSwitchOn());
        return json;
    }

    /** Pickers: entities of a type whose label contains {@code q}, at most {@code limit} (50). */
    @GetMapping(value = "/entities", produces = MediaType.APPLICATION_JSON_VALUE)
    public List<Map<String, String>> entities(@RequestParam String type, @RequestParam(required = false) String q,
                                              @RequestParam(defaultValue = "20") int limit) {
        support.requireManager();
        EntityType entityType;
        try {
            entityType = EntityType.valueOf(type);
        } catch (IllegalArgumentException e) {
            throw new ProcessRequestException(Kind.INVALID, "process.error.entityType");
        }
        return references.search(entityType, q, limit).stream()
                .map(o -> Map.of("ref", o.ref(), "label", o.label())).collect(Collectors.toList());
    }

    private Map<String, Object> option(String id, String labelKey) {
        Map<String, Object> json = new LinkedHashMap<>();
        json.put("id", id);
        json.put("label", support.label(labelKey, id));
        return json;
    }

    private Map<String, Object> trigger(TriggerEvent event) {
        Map<String, Object> json = option(event.name(), "process.trigger." + event.name());
        json.put("statusType", switch (event) {
            case ASSESSMENT_STATUS_CHANGED -> "ASSESSMENT";
            case GOVERNANCE_TASK_STATUS_CHANGED -> "TASK";
            default -> null;
        });
        return json;
    }

    private Map<String, Object> field(ConditionField field) {
        Map<String, Object> json = option(field.path(), "process.field." + field.path().replace('.', '_'));
        json.put("kind", field.kind().name());
        json.put("operators", field.operators().stream().map(Enum::name).sorted().toList());
        return json;
    }

    private Map<String, Object> path(String path) {
        Map<String, Object> json = new LinkedHashMap<>();
        json.put("path", path);
        json.put("label", support.label("process.path." + path.replace('.', '_'), path));
        json.put("entityType", ContextPaths.typeOf(path).map(Enum::name).orElse(null));
        json.put("email", ContextPaths.isEmailPath(path));
        return json;
    }
}
