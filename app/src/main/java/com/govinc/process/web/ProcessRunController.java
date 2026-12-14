package com.govinc.process.web;

import com.govinc.process.ProcessRequestException;
import com.govinc.process.ProcessRequestException.Kind;
import com.govinc.process.action.ApprovalService;
import com.govinc.process.engine.ProcessEngine;
import com.govinc.process.engine.ProcessExecutor;
import com.govinc.process.engine.ProcessRun;
import com.govinc.process.engine.ProcessRunRepository;
import com.govinc.process.engine.ProcessStepRun;
import com.govinc.process.engine.ProcessStepRunRepository;
import com.govinc.process.engine.RunStatus;
import com.govinc.process.engine.TriggerInfo;
import com.govinc.process.entity.EntityRef;
import com.govinc.process.entity.EntityResolverRegistry;
import com.govinc.process.entity.EntityType;
import com.govinc.user.User;
import jakarta.persistence.criteria.Predicate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * {@code /api/process-runs}: the run log (filter, step details) and the decisions on waiting runs. Approving and
 * rejecting is reserved for the approvers of the waiting step; cancelling a waiting run for ADMIN and ISM.
 */
@RestController
@RequestMapping("/api/process-runs")
public class ProcessRunController {

    private static final int MAX_PAGE_SIZE = 100;

    @Autowired
    private ProcessApiSupport support;
    @Autowired
    private ProcessRunRepository runs;
    @Autowired
    private ProcessStepRunRepository steps;
    @Autowired
    private ProcessEngine engine;
    @Autowired
    private ProcessExecutor executor;
    @Autowired
    private ApprovalService approvals;
    @Autowired
    private EntityResolverRegistry references;

    @GetMapping(produces = MediaType.APPLICATION_JSON_VALUE)
    public Map<String, Object> list(@RequestParam(required = false) Long definitionId, @RequestParam(required = false) String status,
                                    @RequestParam(required = false) String entityType, @RequestParam(required = false) Long entityId,
                                    @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "25") int size) {
        support.requireManager();
        RunStatus runStatus = parseStatus(status);
        Specification<ProcessRun> filter = (root, query, cb) -> {
            List<Predicate> all = new ArrayList<>();
            if (definitionId != null) all.add(cb.equal(root.get("definition").get("id"), definitionId));
            if (runStatus != null) all.add(cb.equal(root.get("status"), runStatus));
            if (entityType != null && !entityType.isBlank()) all.add(cb.equal(root.get("triggerEntityType"), entityType));
            if (entityId != null) all.add(cb.equal(root.get("triggerEntityId"), entityId));
            return cb.and(all.toArray(new Predicate[0]));
        };
        Page<ProcessRun> result = runs.findAll(filter, PageRequest.of(Math.max(0, page), Math.min(Math.max(1, size), MAX_PAGE_SIZE),
                Sort.by(Sort.Direction.DESC, "startedAt", "id")));
        Map<String, Object> json = new LinkedHashMap<>();
        json.put("total", result.getTotalElements());
        json.put("page", result.getNumber());
        json.put("size", result.getSize());
        json.put("items", result.getContent().stream().map(this::summary).toList());
        return json;
    }

    @GetMapping(value = "/{id}", produces = MediaType.APPLICATION_JSON_VALUE)
    public Map<String, Object> get(@PathVariable Long id) {
        User user = support.requireManager();
        ProcessRun run = find(id);
        Map<String, Object> json = summary(run);
        List<ProcessStepRun> logged = steps.findByRunIdOrderBySequenceAsc(id);
        json.put("steps", logged.stream().map(this::step).toList());
        String waitingNode = logged.stream().filter(s -> s.getStatus() == RunStatus.WAITING_APPROVAL).map(ProcessStepRun::getNodeId)
                .reduce((first, second) -> second).orElse(null);
        json.put("waitingNodeId", run.getStatus() == RunStatus.WAITING_APPROVAL ? waitingNode : null);
        json.put("canDecide", waitingNode != null && run.getStatus() == RunStatus.WAITING_APPROVAL && approvals.canDecide(user, id, waitingNode));
        return json;
    }

    /** The approver agrees; the run continues in the background. */
    @PostMapping(value = "/{id}/approve", produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<Map<String, Object>> approve(@PathVariable Long id) {
        User user = support.requireManager();
        String node = decidableNode(id, user);
        try {
            engine.beginApproval(id, node, user);
        } catch (IllegalStateException e) {
            throw new ProcessRequestException(Kind.CONFLICT, "process.error.notWaiting");
        }
        executor.execute(() -> engine.continueRun(id, node));
        return ResponseEntity.status(HttpStatus.ACCEPTED).body(Map.of("runId", id));
    }

    /** The approver declines; the run ends. */
    @PostMapping(value = "/{id}/reject", produces = MediaType.APPLICATION_JSON_VALUE)
    public Map<String, Object> reject(@PathVariable Long id) {
        User user = support.requireManager();
        String node = decidableNode(id, user);
        try {
            engine.reject(id, node, user);
        } catch (IllegalStateException e) {
            throw new ProcessRequestException(Kind.CONFLICT, "process.error.notWaiting");
        }
        return summary(find(id));
    }

    /** ADMIN and ISM can cancel a run that waits for an approval. */
    @PostMapping(value = "/{id}/cancel", produces = MediaType.APPLICATION_JSON_VALUE)
    public Map<String, Object> cancel(@PathVariable Long id, @RequestBody(required = false) Map<String, Object> ignored) {
        User user = support.requireManager();
        ProcessRun run = find(id);
        if (run.getStatus() != RunStatus.WAITING_APPROVAL) {
            throw new ProcessRequestException(Kind.CONFLICT, "process.error.notWaiting");
        }
        try {
            engine.cancel(id, user);
        } catch (IllegalStateException e) {
            throw new ProcessRequestException(Kind.CONFLICT, "process.error.notWaiting");
        }
        return summary(find(id));
    }

    // ---------------------------------------------------------------- helpers

    private String decidableNode(Long id, User user) {
        ProcessRun run = find(id);
        if (run.getStatus() != RunStatus.WAITING_APPROVAL) {
            throw new ProcessRequestException(Kind.CONFLICT, "process.error.notWaiting");
        }
        String node = steps.findByRunIdOrderBySequenceAsc(id).stream().filter(s -> s.getStatus() == RunStatus.WAITING_APPROVAL)
                .map(ProcessStepRun::getNodeId).reduce((first, second) -> second)
                .orElseThrow(() -> new ProcessRequestException(Kind.CONFLICT, "process.error.notWaiting"));
        if (!approvals.canDecide(user, id, node)) {
            throw new ProcessRequestException(Kind.FORBIDDEN, "process.error.notApprover");
        }
        return node;
    }

    private ProcessRun find(Long id) {
        return runs.findById(id).orElseThrow(() -> new ProcessRequestException(Kind.NOT_FOUND, "process.error.runNotFound"));
    }

    private static RunStatus parseStatus(String status) {
        if (status == null || status.isBlank()) {
            return null;
        }
        try {
            return RunStatus.valueOf(status);
        } catch (IllegalArgumentException e) {
            throw new ProcessRequestException(Kind.INVALID, "process.error.statusInvalid");
        }
    }

    private Map<String, Object> summary(ProcessRun run) {
        Map<String, Object> json = new LinkedHashMap<>();
        json.put("id", run.getId());
        json.put("definitionId", run.getDefinition().getId());
        json.put("processName", run.getDefinition().getName());
        json.put("versionNumber", run.getVersion().getVersionNumber());
        json.put("status", run.getStatus().name());
        json.put("event", run.getTriggerEvent());
        json.put("from", run.getTriggerFrom());
        json.put("to", run.getTriggerTo());
        json.put("entityType", run.getTriggerEntityType());
        json.put("entityId", run.getTriggerEntityId());
        json.put("entityLabel", entityLabel(run));
        json.put("startedAt", run.getStartedAt());
        json.put("finishedAt", run.getFinishedAt());
        json.put("error", run.getError());
        json.put("chainDepth", run.getChainDepth());
        json.put("parentRunId", run.getParentRunId());
        return json;
    }

    private String entityLabel(ProcessRun run) {
        if (run.getTriggerEntityId() == null) {
            return null;
        }
        EntityType type = TriggerInfo.ASSESSMENT.equals(run.getTriggerEntityType()) ? EntityType.ASSESSMENT
                : TriggerInfo.GOVERNANCE_TASK.equals(run.getTriggerEntityType()) ? EntityType.GOVERNANCE_TASK : null;
        return type == null ? null : references.label(EntityRef.of(type, run.getTriggerEntityId()));
    }

    private Map<String, Object> step(ProcessStepRun step) {
        Map<String, Object> json = new LinkedHashMap<>();
        json.put("sequence", step.getSequence());
        json.put("nodeId", step.getNodeId());
        json.put("nodeKind", step.getNodeKind());
        json.put("status", step.getStatus().name());
        json.put("input", step.getInputSummary());
        json.put("output", step.getOutput());
        json.put("error", step.getError());
        json.put("rationale", step.getAiRationale());
        json.put("actor", step.getActor());
        json.put("startedAt", step.getStartedAt());
        json.put("finishedAt", step.getFinishedAt());
        json.put("durationMs", step.getDurationMs());
        json.put("approvalTaskId", step.getApprovalTaskId());
        return json;
    }
}
