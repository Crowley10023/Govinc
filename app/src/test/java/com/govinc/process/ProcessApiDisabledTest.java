package com.govinc.process;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** CR-006 S1: with {@code app.process.enabled=false} the process API does not exist, even for administrators. */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:cr006_api_off;DB_CLOSE_DELAY=-1;DB_CLOSE_ON_EXIT=false;NON_KEYWORDS=USER,VALUE",
        "app.process.enabled=false"})
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class ProcessApiDisabledTest {

    @Autowired private MockMvc mockMvc;

    @Test
    void everyEndpointAnswers404WhileTheFeatureIsOff() throws Exception {
        for (String endpoint : new String[] {"/api/process-definitions", "/api/process-definitions/1", "/api/process-runs", "/api/process-runs/1",
                "/api/process-lookups/meta", "/api/process-lookups/entities?type=USER"}) {
            mockMvc.perform(get(endpoint).with(user("off-admin").roles("ADMIN"))).andExpect(status().isNotFound());
        }
        mockMvc.perform(post("/api/process-definitions").with(user("off-admin").roles("ADMIN")).with(csrf())
                .contentType(MediaType.APPLICATION_JSON).content("{\"name\":\"x\",\"type\":\"GENERAL\"}")).andExpect(status().isNotFound());
        mockMvc.perform(post("/api/process-runs/1/approve").with(user("off-admin").roles("ADMIN")).with(csrf())).andExpect(status().isNotFound());
        for (String page : new String[] {"/security-process", "/security-process/runs", "/security-process/1"}) {
            mockMvc.perform(get(page).with(user("off-admin").roles("ADMIN"))).andExpect(status().isNotFound());
        }
    }
}
