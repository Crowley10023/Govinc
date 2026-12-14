package com.govinc;

import com.govinc.entity.GeneralConfig;
import com.govinc.process.definition.ProcessDefinition;
import com.govinc.process.definition.ProcessDefinitionRepository;
import com.govinc.process.definition.ProcessDefinitionService;
import com.govinc.process.definition.ProcessState;
import com.govinc.process.definition.ProcessType;
import com.govinc.process.definition.ReturnProcessSeeder;
import com.govinc.process.definition.graph.GraphNode;
import com.govinc.process.definition.graph.NodeKind;
import com.govinc.process.definition.graph.ProcessGraph;
import com.govinc.process.definition.graph.ProcessGraphCodec;
import com.govinc.repository.GeneralConfigRepository;
import com.govinc.service.GeneralConfigService;
import com.govinc.user.Role;
import com.govinc.user.User;
import com.govinc.user.UserRepository;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.TestMethodOrder;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * CR-008 point 6: the process "Assessment returned for rework" is seeded once per installation (own marker in the general
 * configuration), owned by the first administrator, inactive without one, and never comes back once deleted.
 */
@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:cr008_return_seed;DB_CLOSE_DELAY=-1;DB_CLOSE_ON_EXIT=false;NON_KEYWORDS=USER,VALUE")
@ActiveProfiles("test")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class ReturnProcessSeederTest {

    @Autowired private ReturnProcessSeeder seeder;
    @Autowired private ProcessDefinitionService service;
    @Autowired private ProcessDefinitionRepository definitions;
    @Autowired private ProcessGraphCodec codec;
    @Autowired private UserRepository users;
    @Autowired private GeneralConfigService configService;
    @Autowired private GeneralConfigRepository configRepository;

    private List<ProcessDefinition> seededDefinitions() {
        return definitions.findAll().stream().filter(d -> d.getName().startsWith(ReturnProcessSeeder.NAME)).toList();
    }

    private void freshInstallation() {
        for (ProcessDefinition definition : seededDefinitions()) {
            if (definition.getState() == ProcessState.ACTIVE) {
                service.deactivate(definition.getId(), null);
            }
            service.delete(definition.getId());
        }
        GeneralConfig config = configService.getOrCreate();
        config.setReturnProcessSeeded(false);
        configRepository.save(config);
    }

    @Test
    @Order(1)
    void theStartupSeedsAnInactiveValidProcessWhenThereIsNoAdministrator() {
        assertThat(users.findByRoleOrderByIdAsc(Role.ADMIN)).isEmpty();
        assertThat(configService.getOrCreate().isReturnProcessSeeded()).isTrue();

        assertThat(seededDefinitions()).singleElement().satisfies(definition -> {
            assertThat(definition.getName()).isEqualTo("Assessment returned for rework");
            assertThat(definition.getType()).isEqualTo(ProcessType.GENERAL);
            assertThat(definition.getState()).isEqualTo(ProcessState.INACTIVE);
            assertThat(service.validate(definition.getId())).as("the seeded graph is valid").isEmpty();
        });
    }

    @Test
    @Order(2)
    void theGraphMailsTheInternalAndExternalIntervieweesOnReviewToOpen() {
        ProcessDefinition definition = seededDefinitions().get(0);
        ProcessGraph graph = codec.parse(service.workingVersion(definition.getId()).orElseThrow().getGraphJson());

        GraphNode trigger = graph.nodesOfKind(NodeKind.TRIGGER).get(0);
        assertThat(trigger.text("event")).isEqualTo("ASSESSMENT_STATUS_CHANGED");
        assertThat(trigger.textList("from")).containsExactly("REVIEW");
        assertThat(trigger.textList("to")).containsExactly("OPEN");

        GraphNode action = graph.nodesOfKind(NodeKind.ACTION).get(0);
        assertThat(action.text("action")).isEqualTo("SEND_EMAIL");
        assertThat(action.text("mode")).isEqualTo("AUTOMATIC");
        Map<?, ?> params = (Map<?, ?>) action.config().get("params");
        assertThat(params.get("recipients")).isEqualTo(List.of("trigger.assessment.externalInterviewees", "trigger.assessment.interviewees"));
        assertThat(params.get("subject")).isEqualTo("Please revise: {assessment.name} (ID {assessment.id})");
        assertThat((String) params.get("body")).contains("{trigger.note}", "{assessment.directLink}", "{actor.name}");
    }

    @Test
    @Order(3)
    void withAnAdministratorTheProcessIsActiveOwnedByTheFirstOneAndSeededOnlyOnce() {
        freshInstallation();
        User first = new User("rs-admin-1", "Admin", "rs-admin-1@example.com");
        first.setRole(Role.ADMIN);
        first = users.save(first);

        ProcessDefinition definition = seeder.seedIfNeeded().orElseThrow();
        assertThat(definition.getState()).isEqualTo(ProcessState.ACTIVE);
        assertThat(definition.getActivatedBy().getId()).isEqualTo(first.getId());

        assertThat(seeder.seedIfNeeded()).isEmpty();
        service.deactivate(definition.getId(), null);
        service.delete(definition.getId());
        assertThat(seeder.seedIfNeeded()).isEmpty();
        assertThat(seededDefinitions()).isEmpty();
    }
}
