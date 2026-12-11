package com.govinc;

import com.govinc.entity.GeneralConfig;
import com.govinc.process.definition.ProcessDefinition;
import com.govinc.process.definition.ProcessDefinitionRepository;
import com.govinc.process.definition.ProcessDefinitionService;
import com.govinc.process.definition.ProcessDefinitionVersion;
import com.govinc.process.definition.ProcessState;
import com.govinc.process.definition.ProcessType;
import com.govinc.process.definition.ReviewProcessSeeder;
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
 * CR-007 C7-30: the process "Assessment ready for review" is seeded once per installation (marker in the general
 * configuration), owned by the first administrator, inactive without one, and never comes back after an administrator
 * deleted or renamed it.
 */
@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:cr007_review_seed;DB_CLOSE_DELAY=-1;DB_CLOSE_ON_EXIT=false;NON_KEYWORDS=USER,VALUE")
@ActiveProfiles("test")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class ReviewProcessSeederTest {

    @Autowired private ReviewProcessSeeder seeder;
    @Autowired private ProcessDefinitionService service;
    @Autowired private ProcessDefinitionRepository definitions;
    @Autowired private ProcessGraphCodec codec;
    @Autowired private UserRepository users;
    @Autowired private GeneralConfigService configService;
    @Autowired private GeneralConfigRepository configRepository;

    private List<ProcessDefinition> seededDefinitions() {
        return definitions.findAll().stream().filter(d -> d.getName().startsWith(ReviewProcessSeeder.NAME)).toList();
    }

    /** Back to a fresh installation: the process and the marker are gone. */
    private void freshInstallation() {
        for (ProcessDefinition definition : seededDefinitions()) {
            if (definition.getState() == ProcessState.ACTIVE) {
                service.deactivate(definition.getId(), null);
            }
            service.delete(definition.getId());
        }
        GeneralConfig config = configService.getOrCreate();
        config.setReviewProcessSeeded(false);
        configRepository.save(config);
    }

    private User admin(String name) {
        User admin = new User(name, "Admin", name + "@example.com");
        admin.setRole(Role.ADMIN);
        return users.save(admin);
    }

    @Test
    @Order(1)
    void theStartupSeedsAnInactiveProcessWhenThereIsNoAdministrator() {
        assertThat(users.findByRoleOrderByIdAsc(Role.ADMIN)).isEmpty();
        assertThat(configService.getOrCreate().isReviewProcessSeeded()).isTrue();

        assertThat(seededDefinitions()).singleElement().satisfies(definition -> {
            assertThat(definition.getName()).isEqualTo("Assessment ready for review");
            assertThat(definition.getType()).isEqualTo(ProcessType.GENERAL);
            assertThat(definition.getState()).isEqualTo(ProcessState.INACTIVE);
            assertThat(service.validate(definition.getId())).as("the seeded graph is valid").isEmpty();
        });
    }

    @Test
    @Order(2)
    void withAnAdministratorTheProcessIsActiveAndOwnedByTheFirstOne() {
        freshInstallation();
        User first = admin("seed-admin-1");
        admin("seed-admin-2");

        ProcessDefinition definition = seeder.seedIfNeeded().orElseThrow();

        assertThat(definition.getState()).isEqualTo(ProcessState.ACTIVE);
        assertThat(definition.getActivatedBy().getId()).isEqualTo(first.getId());
        ProcessDefinitionVersion version = service.workingVersion(definition.getId()).orElseThrow();
        assertThat(version.getVersionNumber()).isEqualTo(1);
        assertThat(version.getState()).isEqualTo(ProcessState.ACTIVE);
        assertThat(version.getActivatedBy().getId()).isEqualTo(first.getId());
    }

    @Test
    @Order(3)
    void theGraphReproducesTheFormerBuiltInBehaviour() {
        ProcessDefinition definition = seededDefinitions().get(0);
        ProcessGraph graph = codec.parse(service.workingVersion(definition.getId()).orElseThrow().getGraphJson());

        GraphNode trigger = graph.nodesOfKind(NodeKind.TRIGGER).get(0);
        assertThat(trigger.text("event")).isEqualTo("ASSESSMENT_STATUS_CHANGED");
        assertThat(trigger.textList("from")).isEmpty();
        assertThat(trigger.textList("to")).containsExactly("REVIEW");

        GraphNode action = graph.nodesOfKind(NodeKind.ACTION).get(0);
        assertThat(action.text("action")).isEqualTo("CREATE_TASK");
        assertThat(action.text("mode")).isEqualTo("AUTOMATIC");
        Map<?, ?> params = (Map<?, ?>) action.config().get("params");
        assertThat(params.get("title")).isEqualTo("Assessment ready for review: {assessment.name}");
        assertThat(params.get("description")).isEqualTo("The assessment '{assessment.name}' is ready for review.");
        assertThat(params.get("assignee")).isEqualTo("trigger.assessment.createdBy");
        assertThat(params.get("createdBy")).isEqualTo("trigger.assessment.createdBy");
        assertThat(graph.nodesOfKind(NodeKind.END)).hasSize(1);
    }

    @Test
    @Order(4)
    void itIsSeededOnlyOnceAndNotRecreatedAfterADeleteOrRename() {
        assertThat(seeder.seedIfNeeded()).isEmpty();
        assertThat(seededDefinitions()).hasSize(1);

        ProcessDefinition definition = seededDefinitions().get(0);
        service.update(definition.getId(), "Renamed review process", null, null, null);
        assertThat(seeder.seedIfNeeded()).isEmpty();
        assertThat(seededDefinitions()).isEmpty();

        service.deactivate(definition.getId(), null);
        service.delete(definition.getId());
        assertThat(seeder.seedIfNeeded()).isEmpty();
        assertThat(definitions.findByTypeAndNameIgnoreCase(ProcessType.GENERAL, ReviewProcessSeeder.NAME)).isEmpty();
        assertThat(definitions.findAll()).as("only the process of CR-008 (returned for rework) is left")
                .noneMatch(d -> !d.getName().startsWith(ReturnProcessSeeder.NAME));
    }

    @Test
    @Order(5)
    void aProcessWithTheSameNameDoesNotBlockTheSeed() {
        freshInstallation();
        service.create(ReviewProcessSeeder.NAME, null, ProcessType.GENERAL, null, null);

        ProcessDefinition seeded = seeder.seedIfNeeded().orElseThrow();

        assertThat(seeded.getName()).isEqualTo("Assessment ready for review (built-in)");
        assertThat(seeded.getState()).isEqualTo(ProcessState.ACTIVE);
    }
}
