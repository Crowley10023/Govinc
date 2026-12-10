package com.govinc.process.ai;

import com.govinc.process.definition.graph.GraphNode;
import com.govinc.process.engine.AiDecision;
import com.govinc.process.engine.AiDecisionHandler;
import com.govinc.process.engine.ProcessActionException;
import com.govinc.process.engine.RunInfo;
import com.govinc.process.entity.ProcessContext;
import com.govinc.util.OpenAIUtil;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * Asks the configured AI provider and returns only validated decisions. Neither the prompt nor the answer is logged or
 * cached (the call bypasses the prompt cache); the run log keeps the decisions and their rationale, not the prompt.
 * A missing or failing AI ends the step with a clear message and leaves the triggering action untouched.
 */
@Component
public class AiDecisionService implements AiDecisionHandler {

    @Autowired
    private OpenAIUtil openAI;
    @Autowired
    private AiPromptBuilder promptBuilder;

    private final AiDecisionParser parser = new AiDecisionParser();

    @Override
    public List<AiDecision> decide(GraphNode node, ProcessContext context, RunInfo run) {
        List<AiDecisionParser.AllowedOutcome> allowed = AiDecisionParser.allowedOutcomes(node);
        String prompt = promptBuilder.build(node, context, run, allowed);
        String answer;
        try {
            answer = openAI.askAIOrThrow(prompt, false);
        } catch (OpenAIUtil.AiUnavailableException e) {
            throw new ProcessActionException(e.getFailure() == OpenAIUtil.AiFailure.NOT_CONFIGURED
                    ? "The AI is not configured" : "The AI is currently not available");
        }
        return parser.parse(answer, allowed);
    }
}
