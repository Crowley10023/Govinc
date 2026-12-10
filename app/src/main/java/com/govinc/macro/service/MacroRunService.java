package com.govinc.macro.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.govinc.authorization.AuthorizationService;
import com.govinc.macro.model.Macro;
import com.govinc.macro.model.MacroStep;
import com.govinc.macro.step.MacroIssue;
import com.govinc.macro.step.MacroIssues;
import com.govinc.macro.step.MacroPresetCodec;
import com.govinc.macro.step.MacroPresetException;
import com.govinc.macro.step.MacroRecipients;
import com.govinc.macro.step.MacroStepHandler;
import com.govinc.macro.step.MacroStepHandlers;
import com.govinc.macro.step.ResolvedStep;
import com.govinc.macro.step.RunContext;
import com.govinc.macro.step.StepResult;
import com.govinc.user.User;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Runs a macro (CR-007 point 1): the rights are checked again here (D4), the answers are merged with the presets and
 * validated for every step before anything is created, and all steps run in <b>one</b> transaction: if one fails, no
 * step leaves anything behind. Events such as {@code AssessmentCreatedEvent} are published inside the transaction and
 * so reach their {@code AFTER_COMMIT} listeners only when everything succeeded.
 */
@Service
public class MacroRunService {

    private static final Logger log = LoggerFactory.getLogger(MacroRunService.class);

    /** The merged and validated steps of a run; {@code issues} is empty when the macro can be run. */
    public record Plan(Macro macro, List<ResolvedStep> steps, List<MacroIssue> issues) { }

    /** A step failed unexpectedly; the surrounding transaction is rolled back. */
    public static class StepFailedException extends RuntimeException {
        private final int position;
        private final String type;

        public StepFailedException(int position, String type, Throwable cause) {
            super("Step " + position + " (" + type + ") failed", cause);
            this.position = position;
            this.type = type;
        }

        public int position() { return position; }

        public String type() { return type; }
    }

    @Autowired
    private MacroService macroService;
    @Autowired
    private MacroStepHandlers handlers;
    @Autowired
    private MacroPresetCodec codec;
    @Autowired
    private AuthorizationService authorization;
    @PersistenceContext
    private EntityManager entityManager;

    /** Checks the answers and resolves every step without creating anything (the summary page, "Try"). */
    @Transactional(readOnly = true)
    public Plan preview(Long macroId, Map<Integer, Map<String, JsonNode>> answers) {
        Macro macro = accessible(macroId);
        return plan(macro, answers);
    }

    /** Runs all steps in one transaction; invalid answers are reported before the first step runs. */
    @Transactional
    public List<StepResult> run(Long macroId, Map<Integer, Map<String, JsonNode>> answers) {
        Macro macro = accessible(macroId);
        if (!macro.isActive()) {
            throw new MacroRequestException(MacroRequestException.Kind.CONFLICT, "macro.error.inactive");
        }
        Plan plan = plan(macro, answers);
        if (!plan.issues().isEmpty()) {
            throw new MacroRequestException(MacroRequestException.Kind.UNPROCESSABLE, "macro.error.invalidAnswers", plan.issues());
        }
        RunContext context = context(macro);
        List<StepResult> results = new ArrayList<>();
        for (ResolvedStep step : plan.steps()) {
            MacroStepHandler handler = handlers.get(step.type());
            try {
                results.add(handler.execute(step, context));
                // surface database errors in the step that caused them, not at commit
                entityManager.flush();
            } catch (MacroRequestException e) {
                throw e;
            } catch (RuntimeException e) {
                throw new StepFailedException(step.position(), step.type().name(), e);
            }
        }
        runAfterCommit(context);
        return results;
    }

    /** E-mails and the like must not leave before the transaction has committed, and never when it rolls back. */
    private static void runAfterCommit(RunContext context) {
        List<Runnable> actions = context.afterCommitActions();
        if (actions.isEmpty()) {
            return;
        }
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            actions.forEach(MacroRunService::runQuietly);
            return;
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                actions.forEach(MacroRunService::runQuietly);
            }
        });
    }

    private static void runQuietly(Runnable action) {
        try {
            action.run();
        } catch (RuntimeException e) {
            log.error("An action after the macro transaction failed", e);
        }
    }

    private RunContext context(Macro macro) {
        RunContext context = new RunContext(authorization.getCurrentUser(), LocalDate.now());
        String json = macro.getIntervieweesJson();
        if (json != null && !json.isBlank()) {
            try {
                context.setInterviewees(MacroRecipients.parse(codec.readTree(json)));
            } catch (MacroPresetException e) {
                // the stored document was validated on save; an unreadable one counts as none
                log.warn("The interviewees of macro {} cannot be read", macro.getId());
            }
        }
        return context;
    }

    /**
     * The macro, if the current user may use it: 404 when it does not exist (or is hidden: inactive or invalid for a
     * user who cannot manage macros), 403 when the user may not perform every step, 409 when it is invalid.
     */
    @Transactional(readOnly = true)
    public Macro accessible(Long macroId) {
        Macro macro = macroService.find(macroId);
        User user = authorization.getCurrentUser();
        if (user == null || !macroService.permitted(macro)) {
            throw new MacroRequestException(MacroRequestException.Kind.FORBIDDEN, "macro.error.forbidden");
        }
        boolean manager = authorization.canManageMacros();
        if (!manager && !macro.isActive()) {
            throw new MacroRequestException(MacroRequestException.Kind.NOT_FOUND, "macro.error.notFound");
        }
        List<MacroIssue> validity = macroService.validity(macro);
        if (!validity.isEmpty()) {
            if (!manager) {
                throw new MacroRequestException(MacroRequestException.Kind.NOT_FOUND, "macro.error.notFound");
            }
            throw new MacroRequestException(MacroRequestException.Kind.CONFLICT, "macro.error.invalid", validity);
        }
        return macro;
    }

    private Plan plan(Macro macro, Map<Integer, Map<String, JsonNode>> answers) {
        RunContext context = context(macro);
        List<MacroIssue> issues = new ArrayList<>();
        List<ResolvedStep> resolved = new ArrayList<>();
        int stepCount = macro.getSteps().size();
        for (Integer position : answers.keySet()) {
            if (position == null || position < 1 || position > stepCount) {
                issues.add(new MacroIssue("macro.validation.stepUnknown", null, null, List.of(String.valueOf(position))));
            }
        }
        for (MacroStep step : macro.getSteps()) {
            MacroStepHandler handler = handlers.get(step.getType());
            MacroIssues stepIssues = new MacroIssues(step.getPosition());
            resolved.add(handler.resolve(step.getPosition(), codec.parse(step.getPresetsJson()),
                    answers.getOrDefault(step.getPosition(), Map.of()), context, stepIssues));
            issues.addAll(stepIssues.all());
        }
        return new Plan(macro, resolved, issues);
    }
}
