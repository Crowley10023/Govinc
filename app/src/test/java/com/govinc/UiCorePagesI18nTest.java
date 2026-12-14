package com.govinc;

import com.govinc.user.Role;
import com.govinc.user.User;
import com.govinc.user.UserRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** GX migration + i18n checks for login, error/not-authorized and the stereotype pages. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class UiCorePagesI18nTest {

    @Autowired private MockMvc mockMvc;
    @Autowired private UserRepository userRepository;

    @BeforeAll
    void seedAdmin() {
        if (userRepository.findByEmail("admin@example.com").isEmpty()) {
            User admin = new User("admin", "", "admin@example.com");
            admin.setRole(Role.ADMIN);
            userRepository.save(admin);
        }
    }

    @AfterEach
    void resetAdminLanguage() {
        userRepository.findByEmail("admin@example.com").ifPresent(admin -> {
            admin.setPreferredLanguage(null);
            userRepository.save(admin);
        });
    }

    private String page(String url, String lang) throws Exception {
        return mockMvc.perform(get(url).param("lang", lang))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
    }

    @Test
    void login_rendersGxCardInEnglishAndGerman() throws Exception {
        String en = page("/login", "en");
        assertThat(en).contains("class=\"gx gx-auth\"", "name=\"username\"", "name=\"password\"", "Sign in", "gx-langpicker")
                .doesNotContain("??");
        String de = page("/login", "de");
        assertThat(de).contains("lang=\"de\"", "Anmelden", "Benutzername", "Passwort").doesNotContain("??");
    }

    @Test
    void login_showsLocalisedErrors() throws Exception {
        String invalid = mockMvc.perform(get("/login").param("error", "").param("lang", "de"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(invalid).contains("Benutzername oder Passwort ist ungültig.").doesNotContain("??");

        String oauth = mockMvc.perform(get("/login").param("error", "invalid_grant").param("lang", "en"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(oauth).contains("Authorization error", "Error code: invalid_grant").doesNotContain("??");

        String expired = mockMvc.perform(get("/login").param("expired", "").param("lang", "en"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(expired).contains("Your session has expired.");
    }

    @Test
    @WithMockUser(username = "admin", roles = {"ADMIN"})
    void notAuthorized_usesGxEmptyState() throws Exception {
        String en = page("/not-authorized", "en");
        assertThat(en).contains("gx-empty", "Access denied", "Your user account does not have the required permissions").doesNotContain("??");
        String de = page("/not-authorized", "de");
        assertThat(de).contains("Zugriff verweigert").doesNotContain("??");
    }

    @Test
    @WithMockUser(username = "admin", roles = {"ADMIN"})
    void assessmentPages_renderGxShellInBothLanguages() throws Exception {
        String[] urls = {"/assessment/list", "/assessment/create", "/assessment/create-campaign",
                "/assessment-urls-list", "/reporting/compare"};
        for (String url : urls) {
            for (String lang : new String[] {"en", "de"}) {
                String html = page(url, lang);
                assertThat(html).as(url + " [" + lang + "]")
                        .contains("id=\"gx-main\"", "gx-page-header", "lang=\"" + lang + "\"")
                        .doesNotContain("??");
            }
        }
    }

    @Test
    @WithMockUser(username = "admin", roles = {"ADMIN"})
    void frameworkPages_renderGxShellInBothLanguages() throws Exception {
        String[] urls = {"/security-catalog/list", "/security-catalog/create", "/security-control-domain/list",
                "/security-control-domain/create", "/security-capability/list", "/security-capability/create",
                "/security-capability/mapping"};
        for (String url : urls) {
            for (String lang : new String[] {"en", "de"}) {
                String html = page(url, lang);
                assertThat(html).as(url + " [" + lang + "]")
                        .contains("id=\"gx-main\"", "gx-page-header", "lang=\"" + lang + "\"")
                        .doesNotContain("??");
            }
        }
    }

    @Test
    @WithMockUser(username = "admin", roles = {"ADMIN"})
    void organisationAndMaturityPages_renderGxShellInBothLanguages() throws Exception {
        String[] urls = {"/maturitymodel/list", "/maturitymodel/edit", "/maturityanswer/list", "/maturityanswer/create",
                "/orgunits/list", "/orgunits/create", "/orgunits/tree-view", "/orgservices/list", "/orgservices/create",
                "/orgservice-assessment/list", "/security-control/orgservice-mapping",
                "/security-control/list", "/security-control/create"};
        for (String url : urls) {
            for (String lang : new String[] {"en", "de"}) {
                String html = page(url, lang);
                assertThat(html).as(url + " [" + lang + "]")
                        .contains("id=\"gx-main\"", "lang=\"" + lang + "\"")
                        .doesNotContain("??");
            }
        }
    }

    @Test
    @WithMockUser(username = "admin", roles = {"ADMIN"})
    void reportingGovernanceAndAdminPages_renderGxShellInBothLanguages() throws Exception {
        String[] urls = {"/compliance/view", "/compliance/checks", "/reporting/org-unit", "/capability-report/list",
                "/statistics", "/governance/deviation-analysis", "/governance/projects", "/governance/tasks",
                "/users", "/admin/auth-config", "/config/external-access", "/config/api-keys", "/config/layout",
                "/config/image-upload", "/config/organisation-details", "/config/openai", "/config/ai-cache",
                "/config/general", "/config/database", "/config/email", "/config/error-log"};
        for (String url : urls) {
            for (String lang : new String[] {"en", "de"}) {
                String html = page(url, lang);
                assertThat(html).as(url + " [" + lang + "]")
                        .contains("id=\"gx-main\"", "lang=\"" + lang + "\"")
                        .doesNotContain("??");
            }
        }
    }

    @Test
    void assessmentDirectLanding_isPublicAndLocalised() throws Exception {
        String html = page("/assessment-direct", "de");
        assertThat(html).contains("id=\"assessmentDirectLanding\"", "lang=\"de\"").doesNotContain("??", "mainContainer");
    }

    @Test
    @WithMockUser(username = "admin", roles = {"ADMIN"})
    void stereotypePages_renderInBothLanguages() throws Exception {
        assertThat(page("/assessment-stereotype/list", "en")).contains("gx-page-header", "Assessment stereotypes", "gx-card", "Create stereotype")
                .doesNotContain("??");
        assertThat(page("/assessment-stereotype/list", "de")).contains("Assessment-Stereotypen", "Stereotyp erstellen").doesNotContain("??");
        assertThat(page("/assessment-stereotype/create", "en")).contains("name=\"catalogId\"", "Create stereotype").doesNotContain("??");
        assertThat(page("/assessment-stereotype/create", "de")).contains("Stereotyp erstellen", "Zugehöriger Katalog").doesNotContain("??");
    }
}
