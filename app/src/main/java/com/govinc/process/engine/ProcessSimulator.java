package com.govinc.process.engine;

import com.govinc.process.definition.graph.GraphNode;
import com.govinc.process.definition.graph.ProcessGraph;
import com.govinc.process.entity.ProcessContext;
import com.govinc.user.User;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.TimeUnit;

/**
 * CR-006 S8 dry run: executes a graph against an existing entity with the side-effect-free {@code describe} of every
 * action. Conditions are evaluated for real, nothing is written, no e-mail is sent, no task is created, and the AI is
 * asked only when requested.
 */
@Service
public class ProcessSimulator {

    public record SimulatedStep(String nodeId, String kind, RunStatus status, String description, String error, String rationale) { }

    public record Report(ProcessInterpreter.Result result, String error, List<SimulatedStep> steps) { }

    @Autowired
    private ProcessInterpreter interpreter;
    @Autowired
    private ProcessContextLoader contextLoader;

    public Optional<Report> simulate(ProcessGraph graph, String processName, User owner, String entityType, Long entityId,
                                     User actor, boolean callAi) {
        Optional<ProcessContext> context = contextLoader.load(entityType, entityId, actor);
        return context.map(ctx -> simulate(graph, processName, owner, ctx, callAi));
    }

    public Report simulate(ProcessGraph graph, String processName, User owner, ProcessContext context, boolean callAi) {
        List<SimulatedStep> steps = new ArrayList<>();
        ProcessInterpreter.StepRecorder recorder = new ProcessInterpreter.StepRecorder() {
            @Override
            public Object begin(GraphNode node, String inputSummary) {
                return new Object[] {node, inputSummary};
            }

            @Override
            public void finish(Object handle, RunStatus status, String output, String error, String rationale) {
                GraphNode node = (GraphNode) ((Object[]) handle)[0];
                steps.add(new SimulatedStep(node.id(), node.kind() == null ? null : node.kind().name(), status, output, error, rationale));
            }

            @Override
            public Optional<String> storedOutput(String nodeId) {
                return Optional.empty();
            }
        };
        RunInfo info = new RunInfo(null, null, processName, owner, 0);
        ProcessInterpreter.Options options = new ProcessInterpreter.Options(ProcessInterpreter.Mode.DRY_RUN, null, callAi,
                LocalDate.now(), System.nanoTime() + TimeUnit.SECONDS.toNanos(60));
        ProcessInterpreter.Outcome outcome = interpreter.interpret(graph, context, info, options, recorder);
        return new Report(outcome.result(), outcome.error(), steps);
    }
}
