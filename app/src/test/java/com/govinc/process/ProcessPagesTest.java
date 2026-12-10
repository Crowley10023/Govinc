package com.govinc.process;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** CR-006 PE-60...66: the page shells, their access rules and the kill switch in the general configuration. */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:cr006_pages;DB_CLOSE_DELAY=-1;DB_CLOSE_ON_EXIT=false;NON_KEYWORDS=USER,VALUE",
        "app.process.enabled=true"})
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class ProcessPagesTest {

    @Autowired private MockMvc mockMvc;
    @Autowired private ProcessFeatureService feature;

    @AfterEach
    void reset() {
        feature.setKillSwitch(false);
    }

    @Test
    void administratorsAndSecurityManagersGetTheThreePages() throws Exception {
        mockMvc.perform(get("/security-process").with(user("pg-admin").roles("ADMIN")))
                .andExpect(status().isOk()).andExpect(content().string(containsString("id=\"processCreateBtn\"")));
        mockMvc.perform(get("/security-process/runs").with(user("pg-ism").roles("INFORMATION_SECURITY_MANAGER")))
                .andExpect(status().isOk()).andExpect(content().string(containsString("id=\"runsTable\"")));
        mockMvc.perform(get("/security-process/42").with(user("pg-admin").roles("ADMIN")))
                .andExpect(status().isOk()).andExpect(content().string(containsString("data-process-id=\"42\"")));
    }

    @Test
    void otherRolesAreNotAllowed() throws Exception {
        for (String role : new String[] {"ASSESSOR", "ASSESSMENT_DELEGATE", "ORGANISATION_TEAM_LEADER"}) {
            mockMvc.perform(get("/security-process").with(user("pg-" + role).roles(role))).andExpect(status().is3xxRedirection());
            mockMvc.perform(get("/security-process/runs").with(user("pg-" + role).roles(role))).andExpect(status().is3xxRedirection());
        }
    }

    @Test
    void killSwitchIsOnlyChangedThroughTheGeneralConfiguration() throws Exception {
        mockMvc.perform(get("/config/general").with(user("pg-admin").roles("ADMIN")))
                .andExpect(status().isOk()).andExpect(content().string(containsString("id=\"processKillSwitch\"")));

        mockMvc.perform(post("/config/general").with(user("pg-admin").roles("ADMIN")).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"processKillSwitch\":true}"))
                .andExpect(status().isOk()).andExpect(content().string(containsString("\"processKillSwitch\":true")));
        assertThat(feature.isKillSwitchOn()).isTrue();
        assertThat(feature.isAcceptingRuns()).isFalse();

        // a save without the flag leaves it alone
        mockMvc.perform(post("/config/general").with(user("pg-admin").roles("ADMIN")).with(csrf())
                .contentType(MediaType.APPLICATION_JSON).content("{\"sessionTimeoutMinutes\":30}")).andExpect(status().isOk());
        assertThat(feature.isKillSwitchOn()).isTrue();

        mockMvc.perform(post("/config/general").with(user("pg-admin").roles("ADMIN")).with(csrf())
                .contentType(MediaType.APPLICATION_JSON).content("{\"processKillSwitch\":false}")).andExpect(status().isOk());
        assertThat(feature.isKillSwitchOn()).isFalse();
    }
}
