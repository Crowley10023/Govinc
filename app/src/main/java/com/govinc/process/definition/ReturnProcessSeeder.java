package com.govinc.process.definition;

import com.govinc.entity.GeneralConfig;
import com.govinc.process.definition.graph.GraphEdge;
import com.govinc.process.definition.graph.GraphNode;
import com.govinc.process.definition.graph.NodeKind;
import com.govinc.process.definition.graph.ProcessGraph;
import com.govinc.process.definition.graph.ProcessGraphCodec;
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
 * CR-008 point 6: the notification of the interviewees when an assessment is returned for rework ships as a seeded process
 * definition, with the same rules as {@link ReviewProcessSeeder}: created once per installation (marker in
 * {@link GeneralConfig}), so it can be changed, deactivated or deleted and never comes back; the owner is the first
 * administrator, without one the process is seeded inactive and a warning is logged.
 */
@Component
public class ReturnProcessSeeder {

    private static final Logger logger = LoggerFactory.getLogger(ReturnProcessSeeder.class);

    public static final String NAME = "Assessment returned for rework";
    public static final String DESCRIPTION = "Informs the internal and external interviewees by e-mail when an assessment in review is "
            + "returned for rework: the note of the reviewer, the direct link and the ID of the assessment. "
            + "Seeded by the application; it can be changed or deactivated.";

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
        if (config.isReturnProcessSeeded()) {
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
                    + "activate it under Security Framework > Security processes to mail returned assessments", name);
        }
        config.setReturnProcessSeeded(true);
        generalConfigRepository.save(config);
        return Optional.of(definitions.findById(definition.getId()).orElse(definition));
    }

    /** Trigger: REVIEW to OPEN; action: one e-mail per internal and external interviewee, in the recipient's language. */
    static ProcessGraph graph() {
        Map<String, Object> trigger = Map.of("event", "ASSESSMENT_STATUS_CHANGED", "from", List.of("REVIEW"), "to", List.of("OPEN"));
        Map<String, Object> params = Map.of(
                "recipients", List.of("trigger.assessment.externalInterviewees", "trigger.assessment.interviewees"),
                "subject", "Please revise: {assessment.name} (ID {assessment.id})",
                "subjectKey", "process.text.returnMail.subject",
                "body", "The assessment \"{assessment.name}\" (ID {assessment.id}) was returned for rework by {actor.name}.\n\n"
                        + "Note from the reviewer:\n{trigger.note}\n\n"
                        + "Please revise the answers and submit the assessment again:\n{assessment.directLink}",
                "bodyKey", "process.text.returnMail.body");
        Map<String, Object> action = Map.of("action", "SEND_EMAIL", "mode", "AUTOMATIC", "params", params);
        return new ProcessGraph(ProcessGraph.CURRENT_SCHEMA_VERSION, List.of(
                new GraphNode("trigger", NodeKind.TRIGGER, "Assessment is returned for rework", 80, 120, trigger),
                new GraphNode("sendEmail", NodeKind.ACTION, "Inform the interviewees", 380, 120, action),
                new GraphNode("end", NodeKind.END, "End", 680, 120, Map.of())),
                List.of(new GraphEdge("trigger-sendEmail", "trigger", "sendEmail", null),
                        new GraphEdge("sendEmail-end", "sendEmail", "end", null)));
    }
}
