package com.govinc;

import com.govinc.catalog.AiSummaryPrompts;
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

/** CR-007 C7-40: the AI summary prompt of the catalog editor (storage, built-in prompt hint, length limit) and its resolution. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class SecurityCatalogAiPromptTest {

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
        model.setName("C740-model-" + UUID.randomUUID());
        model.setDescription("C7-40 test model");
        maturityModelId = maturityModelRepository.save(model).getId();
    }

    private org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder save(Long id, String name, String prompt) {
        var request = post("/security-catalog/edit").with(csrf())
                .param("name", name).param("description", "desc").param("revision", "1")
                .param("maturityModelId", String.valueOf(maturityModelId));
        if (id != null) {
            request.param("id", String.valueOf(id));
        }
        if (prompt != null) {
            request.param("aiSummaryPrompt", prompt);
        }
        return request;
    }

    private SecurityCatalog find(String name) {
        return securityCatalogRepository.findAll().stream().filter(c -> name.equals(c.getName())).findFirst().orElseThrow();
    }

    @Test
    @WithMockUser(username = "admin", roles = {"ADMIN"})
    void thePromptIsStoredTrimmedAndShownInTheEditor() throws Exception {
        String name = "C740-" + UUID.randomUUID();
        mockMvc.perform(save(null, name, "  Summarize for the CISO.  ")).andExpect(status().is3xxRedirection());

        SecurityCatalog saved = find(name);
        assertThat(saved.getAiSummaryPrompt()).isEqualTo("Summarize for the CISO.");

        String html = mockMvc.perform(get("/security-catalog/edit").param("id", String.valueOf(saved.getId())))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(html).contains("Summarize for the CISO.");
        assertThat(html).contains("id=\"aiSummaryPromptBuiltIn\"").contains(AiSummaryPrompts.DEFAULT);
        assertThat(html).contains("maxlength=\"" + AiSummaryPrompts.MAX_LENGTH + "\"");
    }

    @Test
    @WithMockUser(username = "admin", roles = {"ADMIN"})
    void theBuiltInPromptIsOfferedOnTheCreateForm() throws Exception {
        String html = mockMvc.perform(get("/security-catalog/create"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(html).contains("id=\"aiSummaryPrompt\"").contains(AiSummaryPrompts.DEFAULT);
    }

    @Test
    @WithMockUser(username = "admin", roles = {"ADMIN"})
    void aBlankPromptIsStoredAsNothingAndCanClearAnExistingPrompt() throws Exception {
        String name = "C740-" + UUID.randomUUID();
        mockMvc.perform(save(null, name, "Something")).andExpect(status().is3xxRedirection());
        Long id = find(name).getId();

        mockMvc.perform(save(id, name, "   \n ")).andExpect(status().is3xxRedirection());

        assertThat(securityCatalogRepository.findById(id).orElseThrow().getAiSummaryPrompt()).isNull();
    }

    @Test
    @WithMockUser(username = "admin", roles = {"ADMIN"})
    void aPromptOverTheLimitIsRejectedAndNothingIsSaved() throws Exception {
        String name = "C740-long-" + UUID.randomUUID();
        String tooLong = "x".repeat(AiSummaryPrompts.MAX_LENGTH + 1);

        String html = mockMvc.perform(save(null, name, tooLong)).andExpect(status().isBadRequest())
                .andReturn().getResponse().getContentAsString();

        assertThat(html).contains("id=\"aiSummaryPromptError\"");
        assertThat(securityCatalogRepository.findAll()).noneMatch(c -> name.equals(c.getName()));
    }

    @Test
    @WithMockUser(username = "admin", roles = {"ADMIN"})
    void aPromptOfExactlyTheLimitIsAccepted() throws Exception {
        String name = "C740-max-" + UUID.randomUUID();
        mockMvc.perform(save(null, name, "y".repeat(AiSummaryPrompts.MAX_LENGTH))).andExpect(status().is3xxRedirection());
        assertThat(find(name).getAiSummaryPrompt()).hasSize(AiSummaryPrompts.MAX_LENGTH);
    }

    @Test
    void resolutionUsesTheCatalogPromptElseTheBuiltInPrompt() {
        SecurityCatalog catalog = new SecurityCatalog();
        assertThat(AiSummaryPrompts.resolve(catalog)).isEqualTo(AiSummaryPrompts.DEFAULT);
        assertThat(AiSummaryPrompts.resolve(null)).isEqualTo(AiSummaryPrompts.DEFAULT);
        catalog.setAiSummaryPrompt(" \t ");
        assertThat(AiSummaryPrompts.resolve(catalog)).isEqualTo(AiSummaryPrompts.DEFAULT);
        catalog.setAiSummaryPrompt(" Own prompt ");
        assertThat(AiSummaryPrompts.resolve(catalog)).isEqualTo("Own prompt");
    }
}
