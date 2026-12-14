package com.govinc.process;

import com.govinc.process.definition.ManualTriggerRetirement;
import com.govinc.process.definition.ProcessDefinition;
import com.govinc.process.definition.ProcessDefinitionRepository;
import com.govinc.process.definition.ProcessDefinitionVersion;
import com.govinc.process.definition.ProcessDefinitionVersionRepository;
import com.govinc.process.definition.ProcessState;
import com.govinc.process.definition.ProcessType;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;

import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

import static com.govinc.process.TestGraphs.action;
import static com.govinc.process.TestGraphs.edge;
import static com.govinc.process.TestGraphs.end;
import static com.govinc.process.TestGraphs.json;
import static com.govinc.process.TestGraphs.trigger;
import static org.assertj.core.api.Assertions.assertThat;

/** CR-007 C7-13 / D7: ACTIVE definitions with the removed MANUAL trigger are set INACTIVE on start; others stay active. */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:cr007_manual;DB_CLOSE_DELAY=-1;DB_CLOSE_ON_EXIT=false;NON_KEYWORDS=USER,VALUE",
        "app.process.enabled=true"})
@ActiveProfiles("test")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class ManualTriggerRetirementTest {

    @Autowired private ManualTriggerRetirement retirement;
    @Autowired private ProcessDefinitionRepository definitions;
    @Autowired private ProcessDefinitionVersionRepository versions;

    private ProcessDefinition activeDefinition(String event) {
        ProcessDefinition definition = new ProcessDefinition();
        definition.setName("Retire " + event + " " + UUID.randomUUID());
        definition.setType(ProcessType.GENERAL);
        definition.setState(ProcessState.ACTIVE);
        definition = definitions.save(definition);
        ProcessDefinitionVersion version = new ProcessDefinitionVersion();
        version.setDefinition(definition);
        version.setGraph(json(List.of(trigger("t", event, null), action("a", "CREATE_TASK", "AUTOMATIC", "{\"title\":\"x\"}"), end("e")),
                List.of(edge("t", "a", null), edge("a", "e", null))), 1);
        version.setState(ProcessState.ACTIVE);
        version.setActivatedAt(LocalDateTime.now());
        versions.save(version);
        return definition;
    }

    @Test
    void activeDefinitionsWithAManualTriggerAreSetInactiveAtStartup() {
        ProcessDefinition manual = activeDefinition("MANUAL");
        ProcessDefinition event = activeDefinition("ASSESSMENT_STATUS_CHANGED");

        retirement.retire();

        assertThat(definitions.findById(manual.getId()).orElseThrow().getState()).isEqualTo(ProcessState.INACTIVE);
        assertThat(versions.findByDefinitionIdOrderByVersionNumberDesc(manual.getId())).allSatisfy(v -> assertThat(v.getState()).isEqualTo(ProcessState.INACTIVE));
        assertThat(definitions.findById(event.getId()).orElseThrow().getState()).isEqualTo(ProcessState.ACTIVE);
        assertThat(versions.findByDefinitionIdOrderByVersionNumberDesc(event.getId())).allSatisfy(v -> assertThat(v.getState()).isEqualTo(ProcessState.ACTIVE));

        retirement.retire();
        assertThat(definitions.findById(event.getId()).orElseThrow().getState()).isEqualTo(ProcessState.ACTIVE);
    }
}
