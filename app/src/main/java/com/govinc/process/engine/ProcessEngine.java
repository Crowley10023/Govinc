package com.govinc.process.engine;

import com.govinc.governance.GovernanceTaskRepository;
import com.govinc.governance.GovernanceTaskService;
import com.govinc.process.ProcessFeatureService;
import com.govinc.process.definition.ProcessDefinitionVersion;
import com.govinc.process.definition.graph.GraphNode;
import com.govinc.process.definition.graph.ProcessGraph;
import com.govinc.process.definition.graph.ProcessGraphCodec;
import com.govinc.process.entity.ProcessContext;
import com.govinc.user.User;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.TimeUnit;

/**
 * Executes process runs step by step. Failures, timeouts and permission problems end the run and are written to the
 * run log; nothing is thrown to the caller, so a process can never break the action that triggered it (S2).
 */
@Service
public class ProcessEngine {

    private static final Logger logger = LoggerFactory.getLogger(ProcessEngine.class);

    @Autowired
    private ProcessTriggerService triggerService;
    @Autowired
    private ProcessRunRepository runRepository;
    @Autowired
    private ProcessStepRunRepository stepRepository;
    @Autowired
    private ProcessContextLoader contextLoader;
    @Autowired
    private ProcessInterpreter interpreter;
    @Autowired
    private ProcessGraphCodec codec;
    @Autowired
    private GovernanceTaskService taskService;
    @Autowired
    private GovernanceTaskRepository taskRepository;

    @Value("${app.process.run-timeout-seconds:120}")
    private int runTimeoutSeconds;

    @Autowired
    private ProcessFeatureService feature;

    /** Creates the matching runs for an event and executes them one after the other. */
    public void handle(TriggerInfo info) {
        try {
            // S1: events that were queued before the kill switch was pulled start nothing
            if (!feature.isAcceptingRuns()) {
                return;
            }
            for (Long runId : triggerService.createRuns(info)) {
                execute(runId);
            }
        } catch (RuntimeException e) {
            logger.warn("Process trigger handling failed for {} {}: {}", info.entityType(), info.entityId(), e.toString());
        }
    }

    /** Executes a PENDING run from its trigger. */
    public void execute(Long runId) {
        run(runId, null);
    }

    /**
     * Continues a run that waits for the approval of {@code nodeId}. The waiting step is closed as approved by
     * {@code approver} and the node is executed (an approval node simply passes).
     */
    public void approve(Long runId, String nodeId, User approver) {
        beginApproval(runId, nodeId, approver);
        continueRun(runId, nodeId);
    }

    /**
     * The synchronous half of an approval: claims the waiting run atomically (exactly one caller wins, a double click
     * or a second approver gets an {@link IllegalStateException}) and closes the waiting step.
     */
    public void beginApproval(Long runId, String nodeId, User approver) {
        ProcessStepRun waiting = waitingStep(runId, nodeId)
                .orElseThrow(() -> new IllegalStateException("The run is not waiting for the approval of " + nodeId));
        if (runRepository.claim(runId, RunStatus.WAITING_APPROVAL, RunStatus.RUNNING) != 1) {
            throw new IllegalStateException("The run is not waiting for an approval");
        }
        waiting.setStatus(RunStatus.SUCCEEDED);
        waiting.setActor(displayName(approver));
        waiting.setFinishedAt(LocalDateTime.now());
        stepRepository.save(waiting);
        closeApprovalTask(waiting, approver, runId);
    }

    /** The asynchronous half of an approval: executes the approved node and the rest of the process. */
    public void continueRun(Long runId, String nodeId) {
        run(runId, nodeId);
    }

    /** The approver declined: the run ends and the waiting step records who rejected it. */
    public void reject(Long runId, String nodeId, User approver) {
        if (runRepository.claim(runId, RunStatus.WAITING_APPROVAL, RunStatus.ABORTED) != 1) {
            throw new IllegalStateException("The run is not waiting for an approval");
        }
        waitingStep(runId, nodeId).ifPresent(step -> {
            step.setStatus(RunStatus.SKIPPED);
            step.setError("Rejected by " + displayName(approver));
            step.setActor(displayName(approver));
            step.setFinishedAt(LocalDateTime.now());
            stepRepository.save(step);
            closeApprovalTask(step, approver, runId);
        });
        finish(runRepository.findById(runId).orElseThrow(), RunStatus.ABORTED, "Rejected by " + displayName(approver));
    }

    /** Cancels a run that waits for an approval. */
    public void cancel(Long runId, User user) {
        if (runRepository.claim(runId, RunStatus.WAITING_APPROVAL, RunStatus.ABORTED) != 1) {
            throw new IllegalStateException("Only a run that waits for an approval can be cancelled");
        }
        stepRepository.findByRunIdOrderBySequenceAsc(runId).stream()
                .filter(step -> step.getStatus() == RunStatus.WAITING_APPROVAL).forEach(step -> {
                    step.setStatus(RunStatus.ABORTED);
                    step.setFinishedAt(LocalDateTime.now());
                    stepRepository.save(step);
                    closeApprovalTask(step, user, runId);
                });
        finish(runRepository.findById(runId).orElseThrow(), RunStatus.ABORTED, "Cancelled by " + displayName(user));
    }

    /**
     * S11: after a restart runs that were executing are marked ABORTED - never silently executed again. Runs that
     * wait for an approval keep waiting: they are resumed only by a person.
     */
    @Transactional
    public int abortInterruptedRuns() {
        List<ProcessRun> interrupted = runRepository.findByStatusIn(List.of(RunStatus.PENDING, RunStatus.RUNNING));
        for (ProcessRun run : interrupted) {
            for (ProcessStepRun step : stepRepository.findByRunIdOrderBySequenceAsc(run.getId())) {
                if (step.getStatus() == RunStatus.RUNNING || step.getStatus() == RunStatus.PENDING) {
                    step.setStatus(RunStatus.ABORTED);
                    step.setFinishedAt(LocalDateTime.now());
                    stepRepository.save(step);
                }
            }
            run.setStatus(RunStatus.ABORTED);
            run.setError("Interrupted by an application restart");
            run.setFinishedAt(LocalDateTime.now());
            runRepository.save(run);
        }
        return interrupted.size();
    }

    // ---------------------------------------------------------------- execution

    private void run(Long runId, String resumeNodeId) {
        ProcessRun run = null;
        try {
            run = runRepository.findById(runId).orElseThrow(() -> new IllegalStateException("Unknown run " + runId));
            if (!feature.isAcceptingRuns()) {
                finish(run, RunStatus.ABORTED, "Stopped: security processes are switched off");
                return;
            }
            run.setStatus(RunStatus.RUNNING);
            runRepository.save(run);

            ProcessDefinitionVersion version = run.getVersion();
            ProcessGraph graph = codec.parse(version.getGraphJson());
            Optional<ProcessContext> context = contextLoader.load(run);
            if (context.isEmpty()) {
                finish(run, RunStatus.FAILED, "The triggering entity no longer exists");
                return;
            }
            RunInfo info = new RunInfo(run.getId(), run.getDefinition().getId(), run.getDefinition().getName(),
                    version.getActivatedBy(), run.getChainDepth());
            restoreCreatedTasks(run, context.get());
            ProcessInterpreter.Options options = new ProcessInterpreter.Options(ProcessInterpreter.Mode.REAL, resumeNodeId, false,
                    LocalDate.now(), System.nanoTime() + TimeUnit.SECONDS.toNanos(Math.max(1, runTimeoutSeconds)));
            ProcessInterpreter.Outcome outcome = interpreter.interpret(graph, context.get(), info, options, new DbRecorder(run));
            switch (outcome.result()) {
                case COMPLETED -> finish(run, RunStatus.SUCCEEDED, null);
                case WAITING_APPROVAL -> {
                    run.setStatus(RunStatus.WAITING_APPROVAL);
                    runRepository.save(run);
                }
                case FAILED -> finish(run, RunStatus.FAILED, outcome.error());
            }
        } catch (RuntimeException e) {
            logger.warn("Process run {} failed: {}", runId, e.toString());
            if (run != null) {
                finish(runRepository.findById(runId).orElse(run), RunStatus.FAILED, e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName());
            }
        }
    }

    /** Tasks created before a pause stay reachable as {@code run.createdTasks}: their ids are read from the run log. */
    private void restoreCreatedTasks(ProcessRun run, ProcessContext context) {
        List<String> outputs = stepRepository.findByRunIdOrderBySequenceAsc(run.getId()).stream().map(ProcessStepRun::getOutput).toList();
        for (Long id : com.govinc.process.action.CreateTaskAction.createdTaskIds(outputs)) {
            taskRepository.findById(id).ifPresent(context.createdTasks()::add);
        }
    }

    /** The approval task that asked for the decision is done once the approver decided (or the run was cancelled). */
    private void closeApprovalTask(ProcessStepRun step, User decider, Long runId) {
        if (step.getApprovalTaskId() == null) {
            return;
        }
        try {
            taskService.changeStatus(step.getApprovalTaskId(), com.govinc.governance.TaskStatus.DONE, decider,
                    com.govinc.process.event.StatusChangeOrigin.PROCESS, runId);
        } catch (RuntimeException e) {
            logger.warn("Approval task {} of run {} could not be closed: {}", step.getApprovalTaskId(), runId, e.toString());
        }
    }

    private void finish(ProcessRun run, RunStatus status, String error) {
        try {
            run.setStatus(status);
            run.setError(error == null ? null : truncate(error, 2000));
            run.setFinishedAt(LocalDateTime.now());
            runRepository.save(run);
        } catch (RuntimeException e) {
            logger.warn("Process run {} could not be finished: {}", run.getId(), e.toString());
        }
    }

    private Optional<ProcessStepRun> waitingStep(Long runId, String nodeId) {
        return stepRepository.findByRunIdOrderBySequenceAsc(runId).stream()
                .filter(step -> step.getStatus() == RunStatus.WAITING_APPROVAL && step.getNodeId().equals(nodeId))
                .reduce((first, second) -> second);
    }

    private static String displayName(User user) {
        if (user == null) {
            return "unknown";
        }
        return ((user.getFirstName() == null ? "" : user.getFirstName()) + " " + (user.getLastName() == null ? "" : user.getLastName())).trim();
    }

    private static String truncate(String text, int max) {
        return text == null || text.length() <= max ? text : text.substring(0, max);
    }

    /** Persists the steps as the interpreter reports them. */
    private final class DbRecorder implements ProcessInterpreter.StepRecorder {
        private final ProcessRun run;
        private int sequence;

        DbRecorder(ProcessRun run) {
            this.run = run;
            this.sequence = stepRepository.findByRunIdOrderBySequenceAsc(run.getId()).size();
        }

        @Override
        public Object begin(GraphNode node, String inputSummary) {
            ProcessStepRun step = new ProcessStepRun();
            step.setRun(run);
            step.setSequence(++sequence);
            step.setNodeId(node.id());
            step.setNodeKind(node.kind() == null ? null : node.kind().name());
            step.setStatus(RunStatus.RUNNING);
            step.setInputSummary(truncate(inputSummary, 2000));
            step.setActor("process");
            step.setStartedAt(LocalDateTime.now());
            return stepRepository.save(step);
        }

        @Override
        public void finish(Object handle, RunStatus status, String output, String error, String rationale) {
            // reload: the approval gateway may have added the approval task id to the step in the meantime
            ProcessStepRun begun = (ProcessStepRun) handle;
            ProcessStepRun step = stepRepository.findById(begun.getId()).orElse(begun);
            step.setStatus(status);
            step.setOutput(truncate(output, 4000));
            step.setError(truncate(error, 2000));
            step.setAiRationale(truncate(rationale, 4000));
            step.setFinishedAt(LocalDateTime.now());
            if (step.getStartedAt() != null) {
                step.setDurationMs(java.time.Duration.between(step.getStartedAt(), step.getFinishedAt()).toMillis());
            }
            stepRepository.save(step);
        }

        @Override
        public Optional<String> storedOutput(String nodeId) {
            return stepRepository.findByRunIdOrderBySequenceAsc(run.getId()).stream()
                    .filter(step -> step.getNodeId().equals(nodeId) && step.getOutput() != null)
                    .reduce((first, second) -> second).map(ProcessStepRun::getOutput);
        }
    }
}
