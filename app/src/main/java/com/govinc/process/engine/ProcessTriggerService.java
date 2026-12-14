package com.govinc.process.engine;

import com.govinc.assessment.Assessment;
import com.govinc.assessment.AssessmentRepository;
import com.govinc.catalog.SecurityCatalog;
import com.govinc.governance.GovernanceTask;
import com.govinc.governance.GovernanceTaskRepository;
import com.govinc.process.definition.ProcessDefinition;
import com.govinc.process.definition.ProcessDefinitionVersion;
import com.govinc.process.definition.ProcessDefinitionVersionRepository;
import com.govinc.process.definition.ProcessState;
import com.govinc.process.definition.ProcessType;
import com.govinc.process.definition.graph.GraphFormatException;
import com.govinc.process.definition.graph.GraphNode;
import com.govinc.process.definition.graph.NodeKind;
import com.govinc.process.definition.graph.ProcessGraph;
import com.govinc.process.definition.graph.ProcessGraphCodec;
import com.govinc.process.entity.CatalogScope;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Finds the active process versions an event matches (trigger event, from/to status, process type and catalogs) and
 * creates one run per version: PENDING when it may execute, SKIPPED - with the reason - when loop protection (S4) or
 * the per-entity rate limit stops it. Events already handled for a version create nothing (S5).
 */
@Component
public class ProcessTriggerService {

    private static final Logger logger = LoggerFactory.getLogger(ProcessTriggerService.class);

    public static final int MAX_CHAIN_DEPTH = 3;

    @Autowired
    private ProcessDefinitionVersionRepository versionRepository;
    @Autowired
    private ProcessRunRepository runRepository;
    @Autowired
    private ProcessGraphCodec codec;
    @Autowired
    private AssessmentRepository assessmentRepository;
    @Autowired
    private GovernanceTaskRepository taskRepository;

    @Value("${app.process.max-runs-per-entity-hour:10}")
    private int maxRunsPerEntityHour;

    /** @return the ids of the runs that are ready to execute */
    @Transactional
    public List<Long> createRuns(TriggerInfo info) {
        Set<Long> entityCatalogs = catalogsOf(info);
        List<Long> pending = new ArrayList<>();
        for (ProcessDefinitionVersion version : versionRepository.findByState(ProcessState.ACTIVE)) {
            ProcessDefinition definition = version.getDefinition();
            if (definition.getState() != ProcessState.ACTIVE || !matches(version, info, entityCatalogs)) {
                continue;
            }
            if (runRepository.existsByVersionIdAndEventId(version.getId(), info.eventId())) {
                continue;
            }
            ProcessRun run = newRun(version, info);
            Optional<String> skipReason = applyLoopProtection(run, definition, info);
            if (skipReason.isEmpty() && runRepository.countByDefinitionIdAndTriggerEntityTypeAndTriggerEntityIdAndStartedAtAfter(
                    definition.getId(), info.entityType(), info.entityId(), LocalDateTime.now().minusHours(1)) >= maxRunsPerEntityHour) {
                skipReason = Optional.of("Rate limit: at most " + maxRunsPerEntityHour + " runs per entity and hour");
            }
            if (skipReason.isPresent()) {
                run.setStatus(RunStatus.SKIPPED);
                run.setError(skipReason.get());
                run.setFinishedAt(LocalDateTime.now());
            }
            run = runRepository.save(run);
            if (skipReason.isEmpty()) {
                pending.add(run.getId());
            }
        }
        return pending;
    }

    private Optional<String> applyLoopProtection(ProcessRun run, ProcessDefinition definition, TriggerInfo info) {
        if (info.processRunId() == null) {
            return Optional.empty();
        }
        ProcessRun parent = runRepository.findById(info.processRunId()).orElse(null);
        if (parent == null) {
            return Optional.empty();
        }
        if (parent.getDefinition().getId().equals(definition.getId())) {
            return Optional.of("A process is not triggered again by its own run");
        }
        if (parent.getChainDepth() + 1 > MAX_CHAIN_DEPTH) {
            return Optional.of("Maximum chain depth " + MAX_CHAIN_DEPTH + " of processes triggering processes reached");
        }
        run.setParentRunId(parent.getId());
        run.setChainDepth(parent.getChainDepth() + 1);
        return Optional.empty();
    }

    private ProcessRun newRun(ProcessDefinitionVersion version, TriggerInfo info) {
        ProcessRun run = new ProcessRun();
        run.setDefinition(version.getDefinition());
        run.setVersion(version);
        run.setEventId(info.eventId());
        run.setTriggerEvent(info.event().name());
        run.setTriggerEntityType(info.entityType());
        run.setTriggerEntityId(info.entityId());
        run.setTriggerActorId(info.actorId());
        run.setTriggerFrom(info.from());
        run.setTriggerTo(info.to());
        run.setTriggerNote(info.note());
        run.setStatus(RunStatus.PENDING);
        run.setStartedAt(LocalDateTime.now());
        return run;
    }

    boolean matches(ProcessDefinitionVersion version, TriggerInfo info, Set<Long> entityCatalogs) {
        GraphNode trigger = triggerNode(version);
        if (trigger == null || !info.event().name().equals(trigger.text("event"))) {
            return false;
        }
        List<String> from = trigger.textList("from");
        List<String> to = trigger.textList("to");
        if ((!from.isEmpty() && !from.contains(info.from())) || (!to.isEmpty() && !to.contains(info.to()))) {
            return false;
        }
        ProcessDefinition definition = version.getDefinition();
        if (definition.getType() == ProcessType.SECURITY_CATALOG) {
            Set<Long> assigned = definition.getCatalogs().stream().map(SecurityCatalog::getId).collect(Collectors.toSet());
            return entityCatalogs.stream().anyMatch(assigned::contains);
        }
        return true;
    }

    private GraphNode triggerNode(ProcessDefinitionVersion version) {
        try {
            ProcessGraph graph = codec.parse(version.getGraphJson());
            List<GraphNode> triggers = graph.nodesOfKind(NodeKind.TRIGGER);
            return triggers.size() == 1 ? triggers.get(0) : null;
        } catch (GraphFormatException e) {
            logger.warn("Active process version {} has an unreadable graph and is ignored", version.getId());
            return null;
        }
    }

    private Set<Long> catalogsOf(TriggerInfo info) {
        if (TriggerInfo.ASSESSMENT.equals(info.entityType())) {
            Assessment assessment = assessmentRepository.findById(info.entityId()).orElse(null);
            return CatalogScope.of(assessment);
        }
        if (TriggerInfo.GOVERNANCE_TASK.equals(info.entityType())) {
            GovernanceTask task = taskRepository.findById(info.entityId()).orElse(null);
            return CatalogScope.of(task);
        }
        return Set.of();
    }
}
