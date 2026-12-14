package com.govinc.macro;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.govinc.catalog.SecurityCatalog;
import com.govinc.catalog.SecurityCatalogRepository;
import com.govinc.macro.model.MacroRepository;
import com.govinc.macro.model.UserLandingMacroRepository;
import com.govinc.user.Role;
import com.govinc.user.User;
import com.govinc.user.UserRepository;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * CR-007 C7-64/C7-65/C7-66: the server rendered parts of the macro UI - the management pages and their access per role,
 * the navigation entry, the landing page section (tiles, personal selection, rights) and the hooks the scripts need.
 */
@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:cr007_macro_ui;DB_CLOSE_DELAY=-1;DB_CLOSE_ON_EXIT=false;NON_KEYWORDS=USER,VALUE")
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class MacroUiPagesTest {

    @Autowired private MockMvc mockMvc;
    @Autowired private ObjectMapper mapper;
    @Autowired private MacroRepository macros;
    @Autowired private UserLandingMacroRepository landingRows;
    @Autowired private SecurityCatalogRepository catalogs;
    @Autowired private UserRepository users;

    private Long catalogId;

    private static RequestPostProcessor admin() { return user("mu-admin").roles("ADMIN"); }
    private static RequestPostProcessor ism() { return user("mu-ism").roles("INFORMATION_SECURITY_MANAGER"); }
    private static RequestPostProcessor assessor() { return user("mu-assessor").roles("ASSESSOR"); }
    private static RequestPostProcessor delegate() { return user("mu-delegate").roles("ASSESSMENT_DELEGATE"); }
    private static RequestPostProcessor leader() { return user("mu-leader").roles("ORGANISATION_TEAM_LEADER"); }

    private void saveUser(String name, Role role) {
        User u = new User(name, "Tester", name + "@local");
        u.setRole(role);
        users.save(u);
    }

    @BeforeAll
    void setUp() {
        saveUser("mu-admin", Role.ADMIN);
        saveUser("mu-ism", Role.INFORMATION_SECURITY_MANAGER);
        saveUser("mu-lang-de", Role.INFORMATION_SECURITY_MANAGER);
        saveUser("mu-lang-cs", Role.INFORMATION_SECURITY_MANAGER);
        saveUser("mu-assessor", Role.ASSESSOR);
        saveUser("mu-delegate", Role.ASSESSMENT_DELEGATE);
        saveUser("mu-leader", Role.ORGANISATION_TEAM_LEADER);
        SecurityCatalog catalog = new SecurityCatalog();
        catalog.setName("MU Catalog");
        catalogId = catalogs.save(catalog).getId();
    }

    @BeforeEach
    void clean() {
        landingRows.deleteAll();
        macros.deleteAll();
    }

    private long createMacro(String name, String description, boolean active) throws Exception {
        ObjectNode root = mapper.createObjectNode();
        root.put("name", name);
        root.put("description", description);
        root.put("icon", "shield");
        root.put("active", active);
        ArrayNode steps = root.putArray("steps");
        ObjectNode step = steps.addObject();
        step.put("type", "CREATE_ASSESSMENT");
        ObjectNode fields = step.putObject("presets");
        fields.put("schemaVersion", 1);
        ObjectNode f = fields.putObject("fields");
        f.putObject("name").put("mode", "FIXED").put("value", name + " {year}");
        f.putObject("catalog").put("mode", "FIXED").put("value", catalogId);
        f.putObject("orgUnit").put("mode", "ASK");
        String content = mockMvc.perform(post("/api/macros").with(ism()).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).characterEncoding("UTF-8").content(root.toString().getBytes(StandardCharsets.UTF_8)))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        JsonNode created = mapper.readTree(content);
        return created.get("id").asLong();
    }

    private String page(String url, RequestPostProcessor who) throws Exception {
        return mockMvc.perform(get(url).with(who)).andExpect(status().isOk()).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
    }

    private void select(long... ids) throws Exception {
        StringBuilder list = new StringBuilder();
        for (long id : ids) list.append(list.length() == 0 ? "" : ",").append(id);
        mockMvc.perform(put("/api/me/landing-macros").with(ism()).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"macroIds\":[" + list + "]}")).andExpect(status().isOk());
    }

    // ---------------------------------------------------------------- management pages

    @Test
    void managementPagesRenderForAdminAndSecurityManager() throws Exception {
        long id = createMacro("UI Page Macro", "d", true);
        for (RequestPostProcessor manager : List.of(admin(), ism())) {
            String list = page("/macros", manager);
            assertThat(list).contains("id=\"macroTable\"").contains("id=\"macroFilter\"").contains("id=\"macroStateFilter\"")
                    .contains("/ui/pages/macro-list.js").contains("id=\"macroOrgUnitModal\"").contains("id=\"macroUserPicker\"")
                    .contains("<title>Macros</title>");

            String created = page("/macros/new", manager);
            assertThat(created).contains("id=\"macroForm\"").contains("id=\"macroSteps\"").contains("id=\"macroAddType\"")
                    .contains("id=\"macroTryBtn\"").contains("<title>New macro</title>")
                    .contains("/ui/pages/macro-editor.js").contains("name=\"_csrf\"");

            String edit = page("/macros/" + id, manager);
            assertThat(edit).contains("data-macro-id=\"" + id + "\"").contains("<title>Edit macro</title>")
                    .contains("id=\"macroDeleteBtn\"");
        }
    }

    @Test
    void otherRolesAndAnonymousUsersAreSentAway() throws Exception {
        long id = createMacro("UI Page Macro", "d", true);
        for (String url : List.of("/macros", "/macros/new", "/macros/" + id)) {
            for (RequestPostProcessor other : List.of(assessor(), delegate(), leader())) {
                mockMvc.perform(get(url).with(other)).andExpect(status().is3xxRedirection());
            }
            mockMvc.perform(get(url)).andExpect(status().is3xxRedirection());
        }
    }

    @Test
    void theNavigationOffersSecurityMacrosInTheSecurityFrameworkSectionOnlyToManagers() throws Exception {
        for (RequestPostProcessor manager : List.of(admin(), ism())) {
            String html = page("/statistics", manager);
            assertThat(html).contains("href=\"/macros\"").contains("Security Macros");
        }
        for (RequestPostProcessor other : List.of(assessor(), delegate(), leader())) {
            assertThat(page("/", other)).doesNotContain("href=\"/macros\"");
        }
        assertThat(page("/macros", ism())).contains("aria-current=\"page\"");
    }

    // ---------------------------------------------------------------- landing page section

    @Test
    void theLandingPageShowsTheMacroSectionAboveMyTasks() throws Exception {
        long id = createMacro("UI Tile Macro", "Creates the yearly assessment", true);
        String html = page("/", ism());
        assertThat(html).contains("id=\"gxMacros\"").contains("data-macro-id=\"" + id + "\"").contains("UI Tile Macro")
                .contains("Creates the yearly assessment").contains("#gx-i-shield")
                .contains("id=\"gxMacrosCustomise\"").contains("id=\"gxMacrosManage\"").contains("href=\"/macros\"")
                .contains("/ui/macro-wizard.js").contains("/ui/landing-macros.js").contains("id=\"macroOrgUnitModal\"");
        assertThat(html.indexOf("id=\"gxMacros\"")).isLessThan(html.indexOf("id=\"gxTasksTitle\""));
        assertThat(html).contains("class=\"gx-tile\"");

        assertThat(page("/", admin())).contains("data-macro-id=\"" + id + "\"").contains("id=\"gxMacrosManage\"");
    }

    @Test
    void theSectionIsHiddenWhenTheUserHasNoVisibleMacro() throws Exception {
        String empty = page("/", ism());
        assertThat(empty).doesNotContain("id=\"gxMacros\"").doesNotContain("/ui/landing-macros.js").doesNotContain("macroOrgUnitModal");

        createMacro("UI Inactive Macro", "off", false);
        assertThat(page("/", ism())).doesNotContain("id=\"gxMacros\"");

        createMacro("UI Active Macro", "on", true);
        for (RequestPostProcessor other : List.of(assessor(), delegate(), leader())) {
            String html = page("/", other);
            assertThat(html).doesNotContain("id=\"gxMacros\"").doesNotContain("UI Active Macro").doesNotContain("id=\"gxMacrosManage\"");
        }
    }

    @Test
    void thePersonalSelectionDecidesWhichTilesAreRendered() throws Exception {
        long first = createMacro("UI Alpha Macro", "a", true);
        long second = createMacro("UI Beta Macro", "b", true);

        String byDefault = page("/", ism());
        assertThat(byDefault.indexOf("UI Alpha Macro")).isGreaterThan(0).isLessThan(byDefault.indexOf("UI Beta Macro"));

        select(second);
        String onlyBeta = page("/", ism());
        assertThat(onlyBeta).contains("data-macro-id=\"" + second + "\"").doesNotContain("data-macro-id=\"" + first + "\"");

        // another user keeps the default list
        assertThat(page("/", admin())).contains("data-macro-id=\"" + first + "\"").contains("data-macro-id=\"" + second + "\"");

        // nothing selected: the section stays (the user must be able to customise) with the hint and without tiles
        select();
        String none = page("/", ism());
        assertThat(none).contains("id=\"gxMacros\"").contains("id=\"gxMacrosCustomise\"").doesNotContain("data-macro-id=")
                .contains("No macros are shown on your landing page");
        assertThat(none).containsPattern("<ul[^>]*id=\"gxMacroTiles\"[^>]*hidden");
    }

    @Test
    void theSectionIsTranslated() throws Exception {
        createMacro("UI Tile Macro", "d", true);
        // the language of a signed-in user is stored in the profile: use users of their own
        String german = mockMvc.perform(get("/").param("lang", "de").with(user("mu-lang-de").roles("INFORMATION_SECURITY_MANAGER")))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat(german).contains("Makros verwalten").contains("Anpassen").doesNotContain("Manage macros");
        String czech = mockMvc.perform(get("/macros").param("lang", "cs").with(user("mu-lang-cs").roles("INFORMATION_SECURITY_MANAGER")))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat(czech).contains("Nové makro").doesNotContain("New macro");
    }
}
