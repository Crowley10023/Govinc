package com.govinc;

import com.govinc.catalog.SecurityCatalog;
import com.govinc.catalog.SecurityCatalogRepository;
import com.govinc.maturity.MaturityModel;
import com.govinc.maturity.MaturityModelRepository;
import com.govinc.user.Role;
import com.govinc.user.User;
import com.govinc.user.UserRepository;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** F-50: the 'Version managed' and 'Qualified feedback' switches of the catalog editor must round-trip. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class SecurityCatalogEditFormTest {

    @Autowired private MockMvc mockMvc;
    @Autowired private UserRepository userRepository;
    @Autowired private MaturityModelRepository maturityModelRepository;
    @Autowired private SecurityCatalogRepository securityCatalogRepository;

    private Long maturityModelId;

    @BeforeAll
    void seed() {
        if (userRepository.findByEmail("admin@example.com").isEmpty()) {
            User admin = new User("admin", "", "admin@example.com");
            admin.setRole(Role.ADMIN);
            userRepository.save(admin);
        }
        MaturityModel model = new MaturityModel();
        model.setName("F50-model-" + UUID.randomUUID());
        model.setDescription("F-50 test model");
        maturityModelId = maturityModelRepository.save(model).getId();
    }

    private SecurityCatalog save(String name, String... flags) throws Exception {
        var request = post("/security-catalog/edit").with(csrf())
                .param("name", name)
                .param("description", "desc")
                .param("revision", "1")
                .param("maturityModelId", String.valueOf(maturityModelId));
        for (String flag : flags) {
            request.param(flag, "true").param("_" + flag, "on");
        }
        mockMvc.perform(request).andExpect(status().is3xxRedirection());
        return securityCatalogRepository.findAll().stream()
                .filter(c -> name.equals(c.getName())).findFirst().orElseThrow();
    }

    @Test
    @WithMockUser(username = "admin", roles = {"ADMIN"})
    void bothSwitches_saveAndRenderAsChecked() throws Exception {
        String name = "F50-on-" + UUID.randomUUID();
        SecurityCatalog saved = save(name, "versionManaged", "qualifiedFeedbackEnabled");
        assertThat(saved.isVersionManaged()).isTrue();
        assertThat(saved.isQualifiedFeedbackEnabled()).isTrue();

        String html = mockMvc.perform(get("/security-catalog/edit").param("id", String.valueOf(saved.getId())))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(html).containsPattern("id=\"versionManaged\"[^>]*checked=\"checked\"|checked=\"checked\"[^>]*id=\"versionManaged\"");
        assertThat(html).containsPattern("id=\"qualifiedFeedbackEnabled\"[^>]*checked=\"checked\"|checked=\"checked\"[^>]*id=\"qualifiedFeedbackEnabled\"");
    }

    @Test
    @WithMockUser(username = "admin", roles = {"ADMIN"})
    void switches_canBeTurnedOffAgain() throws Exception {
        String name = "F50-off-" + UUID.randomUUID();
        Long id = save(name, "versionManaged", "qualifiedFeedbackEnabled").getId();

        mockMvc.perform(post("/security-catalog/edit").with(csrf())
                        .param("id", String.valueOf(id))
                        .param("name", name).param("description", "desc").param("revision", "1")
                        .param("maturityModelId", String.valueOf(maturityModelId))
                        .param("_versionManaged", "on").param("_qualifiedFeedbackEnabled", "on"))
                .andExpect(status().is3xxRedirection());

        SecurityCatalog reloaded = securityCatalogRepository.findById(id).orElseThrow();
        assertThat(reloaded.isVersionManaged()).isFalse();
        assertThat(reloaded.isQualifiedFeedbackEnabled()).isFalse();
    }
}
