package com.govinc.process.definition;

import com.govinc.entity.GeneralConfig;
import com.govinc.process.definition.graph.ProcessGraph;
import com.govinc.process.definition.graph.ProcessGraphCodec;
import com.govinc.process.definition.graph.GraphEdge;
import com.govinc.process.definition.graph.GraphNode;
import com.govinc.process.definition.graph.NodeKind;
import com.govinc.repository.GeneralConfigRepository;
import com.govinc.service.GeneralConfigService;
import com.govinc.user.Role;
import com.govinc.user.User;
import com.govinc.user.UserRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * CR-007 point 2: the former built-in "ready for review" behaviour (a task for the creator of the assessment, which
 * sends the new-task mail) ships as a seeded process definition. It is created once per installation (marker in
 * {@link GeneralConfig}), so an administrator can change, deactivate or delete it and it never comes back. The owner is
 * the first administrator; without one the process is seeded inactive and a warning is logged.
 */
@Component
public class ReviewProcessSeeder {

    private static final Logger logger = LoggerFactory.getLogger(ReviewProcessSeeder.class);

    public static final String NAME = "Assessment ready for review";
    public static final String DESCRIPTION = "Creates a task for the creator of an assessment when it is ready for review. "
            + "The creator is notified by e-mail as for any new task. Seeded by the application; it can be changed or deactivated.";

    @Autowired
    private ProcessDefinitionService service;
    @Autowired
    private ProcessDefinitionRepository definitions;
    @Autowired
    private ProcessGraphCodec codec;
    @Autowired
    private UserRepository userRepository;
    @Autowired
    private GeneralConfigService generalConfigService;
    @Autowired
    private GeneralConfigRepository generalConfigRepository;
    @Autowired
    private PlatformTransactionManager transactionManager;

    @EventListener(ApplicationReadyEvent.class)
    public void seedOnStartup() {
        try {
            seedIfNeeded();
        } catch (RuntimeException e) {
            logger.warn("The process \"{}\" could not be seeded: {}", NAME, e.toString());
        }
    }

    /** @return the seeded definition, or empty when this installation was seeded before */
    public Optional<ProcessDefinition> seedIfNeeded() {
        return new TransactionTemplate(transactionManager).execute(status -> seed());
    }

    private Optional<ProcessDefinition> seed() {
        GeneralConfig config = generalConfigService.getOrCreate();
        if (config.isReviewProcessSeeded()) {
            return Optional.empty();
        }
        User owner = userRepository.findByRoleOrderByIdAsc(Role.ADMIN).stream().findFirst().orElse(null);
        String name = definitions.findByTypeAndNameIgnoreCase(ProcessType.GENERAL, NAME).isPresent() ? NAME + " (built-in)" : NAME;
        ProcessDefinition definition = service.create(name, DESCRIPTION, ProcessType.GENERAL, null, owner);
        service.saveGraph(definition.getId(), codec.toJson(graph()), owner);
        if (owner != null) {
            service.activate(definition.getId(), owner);
            logger.info("The process \"{}\" was seeded and activated (owner {})", name, owner.getEmail());
        } else {
            definition.setState(ProcessState.INACTIVE);
            definitions.save(definition);
            logger.warn("The process \"{}\" was seeded INACTIVE because there is no administrator yet; "
                    + "activate it under Security Framework > Security processes to create review tasks", name);
        }
        config.setReviewProcessSeeded(true);
        generalConfigRepository.save(config);
        return Optional.of(definitions.findById(definition.getId()).orElse(definition));
    }

    /** Trigger: any status to REVIEW; action: the review task for the creator; the creator is also the task creator. */
    static ProcessGraph graph() {
        Map<String, Object> trigger = Map.of("event", "ASSESSMENT_STATUS_CHANGED", "from", List.of(), "to", List.of("REVIEW"));
        Map<String, Object> params = Map.of(
                "title", "Assessment ready for review: {assessment.name}",
                "titleKey", "process.text.reviewTask.title",
                "description", "The assessment '{assessment.name}' is ready for review.",
                "descriptionKey", "process.text.reviewTask.description",
                "assignee", "trigger.assessment.createdBy",
                "createdBy", "trigger.assessment.createdBy");
        Map<String, Object> action = Map.of("action", "CREATE_TASK", "mode", "AUTOMATIC", "params", params);
        return new ProcessGraph(ProcessGraph.CURRENT_SCHEMA_VERSION, List.of(
                new GraphNode("trigger", NodeKind.TRIGGER, "Assessment is ready for review", 80, 120, trigger),
                new GraphNode("createTask", NodeKind.ACTION, "Create review task", 380, 120, action),
                new GraphNode("end", NodeKind.END, "End", 680, 120, Map.of())),
                List.of(new GraphEdge("trigger-createTask", "trigger", "createTask", null),
                        new GraphEdge("createTask-end", "createTask", "end", null)));
    }
}
