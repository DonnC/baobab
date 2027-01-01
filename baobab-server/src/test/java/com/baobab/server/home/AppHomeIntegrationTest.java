package com.baobab.server.home;

import com.baobab.core.Baobab;
import com.baobab.core.realtime.RealtimeMessage;
import com.baobab.core.realtime.RealtimePublisher;
import com.baobab.core.security.BaobabSecurityService;
import com.baobab.core.security.TenantContext;
import com.baobab.core.security.TenantExecution;
import com.baobab.core.utils.BaobabConstants.RealtimeDestinations;
import com.baobab.server.BaobabServerApplication;
import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.AbstractMockHttpServletRequestBuilder;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDate;
import java.util.Set;
import java.util.UUID;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.hasItem;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.after;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** An app's home: whose copy is shown, who may write what in it, what its blocks answer, and how pages learn of changes. */
@SpringBootTest(classes = BaobabServerApplication.class)
@AutoConfigureMockMvc
@ActiveProfiles("test")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class AppHomeIntegrationTest {
    private static final String ADMIN = BaobabSecurityService.ADMIN_EMAIL;
    private static final String HOME = "/api/system/apps/testapp/home";
    private static final String SHIPPED_NOTE = "{\"fieldname\": \"note\", \"type\": \"Html\", \"options\": \"<b>Shipped</b>\", \"depends_on\": \"doc.open > 0\"}";

    @Autowired MockMvc mvc;
    @Autowired TransactionTemplate transactions;
    @MockitoSpyBean RealtimePublisher publisher;

    private String suffix;
    private String clerk;

    @BeforeEach
    void people() throws Exception {
        suffix = UUID.randomUUID().toString().substring(0, 8);
        String role = create("Role", "{\"role_name\": \"Clerk " + suffix + "\"}", "$.id");
        create("RolePermission", "{\"role\": \"" + role + "\", \"module\": \"testapp\", \"has_access\": true}", "$.id");
        create("RolePermission", "{\"role\": \"" + role + "\", \"module\": \"testapp\", \"document_type\": \"Task\", \"has_access\": true, \"has_read\": true}", "$.id");
        clerk = "clerk-" + suffix + "@example.org";
        create("User", "{\"email\": \"" + clerk + "\", \"first_name\": \"Clerk\", \"primary_role\": \"" + role + "\"}", "$.id");
    }

    @AfterEach
    void forget() throws Exception {
        as(delete(HOME).param("level", "SITE"), ADMIN).andExpect(status().isOk());
    }

    @Test
    void theNearestCopyIsShownAndResetGoesBackOneStep() throws Exception {
        as(get(HOME), clerk).andExpect(status().isOk()).andExpect(jsonPath("$.level").value("APP"))
                .andExpect(jsonPath("$.page.title").value("Test app")).andExpect(jsonPath("$.can_design").value(false))
                .andExpect(jsonPath("$.can_ship").value(false)).andExpect(jsonPath("$.outdated").value(false));

        save("USER", "Mine", SHIPPED_NOTE, clerk).andExpect(status().isOk()).andExpect(jsonPath("$.level").value("USER"));
        save("SITE", "Everyone", "", ADMIN).andExpect(status().isOk()).andExpect(jsonPath("$.level").value("SITE"))
                .andExpect(jsonPath("$.can_design").value(true));

        // The clerk keeps their copy and learns that the home below it changed, until they save again.
        as(get(HOME), clerk).andExpect(jsonPath("$.page.title").value("Mine")).andExpect(jsonPath("$.outdated").value(true));
        save("USER", "Mine", "", clerk).andExpect(jsonPath("$.outdated").value(false));
        as(delete(HOME), clerk).andExpect(jsonPath("$.level").value("SITE")).andExpect(jsonPath("$.page.title").value("Everyone"));
        as(delete(HOME).param("level", "SITE"), ADMIN).andExpect(jsonPath("$.level").value("APP"));
    }

    @Test
    void codeNeedsDesignRights() throws Exception {
        save("SITE", "Everyone", "", clerk).andExpect(status().isForbidden());
        save("APP", "Everyone", "", clerk).andExpect(status().isForbidden());
        as(delete(HOME).param("level", "SITE"), clerk).andExpect(status().isForbidden());
        String shippedScript = "\"client_script\": \"frm.set_intro('Shipped')\"";

        // What a designer wrote may stay and move; nothing new may be added.
        put(clerk, "{" + shippedScript + ", \"blocks\": [" + SHIPPED_NOTE + "]}").andExpect(status().isOk());
        put(clerk, "{\"client_script\": \"alert(1)\", \"blocks\": []}").andExpect(status().isForbidden());
        put(clerk, "{\"blocks\": [" + SHIPPED_NOTE.replace("Shipped", "Mine") + "]}").andExpect(status().isForbidden());
        put(clerk, "{\"blocks\": [{\"fieldname\": \"open\", \"type\": \"Number\", \"depends_on\": \"alert(1)\"}]}").andExpect(status().isForbidden());
        put(clerk, "{\"blocks\": [{\"fieldname\": \"x\", \"type\": \"Custom\"}]}").andExpect(status().isForbidden());
        put(clerk, "{\"blocks\": [{\"fieldname\": \"x\", \"type\": \"Links\", \"settings\": {\"links\": [{\"label\": \"A\", \"target\": \" JavaScript:alert(1)\"}]}}]}")
                .andExpect(status().isBadRequest());
        put(clerk, "{\"blocks\": [{\"fieldname\": \"x\", \"type\": \"Links\", \"settings\": {\"links\": [{\"label\": \"A\", \"target\": \"/desk/app/Task?filters=[[\\\"a:b\\\"]]\"}]}}]}")
                .andExpect(status().isOk());
        put(clerk, "{\"blocks\": [{\"fieldname\": \"x\", \"type\": \"Text\"}, {\"fieldname\": \"x\", \"type\": \"Text\"}]}").andExpect(status().isBadRequest());

        // A web page in place of the blocks runs code too: only a designer chooses one, and it is named by its address.
        put(clerk, "{\"web_page\": \"/task/console\", \"blocks\": []}").andExpect(status().isForbidden());
        put(ADMIN, "{\"web_page\": \"javascript:alert(1)\", \"blocks\": []}").andExpect(status().isBadRequest());
        put(ADMIN, "{\"web_page\": \"/task/console\", \"blocks\": []}").andExpect(status().isOk())
                .andExpect(jsonPath("$.page.web_page").value("/task/console"));
        put(ADMIN, "{\"web_page\": \"\", \"blocks\": []}").andExpect(status().isOk())
                .andExpect(jsonPath("$.page.web_page").doesNotExist());
        put(ADMIN, "{\"client_script\": \"frm.set_intro('New')\", \"blocks\": [" + SHIPPED_NOTE.replace("Shipped", "New") + "]}").andExpect(status().isOk());
        as(delete(HOME), ADMIN).andExpect(status().isOk());

        String outsider = "outsider-" + suffix + "@example.org";
        create("User", "{\"email\": \"" + outsider + "\", \"first_name\": \"Out\", \"primary_role\": \""
                + create("Role", "{\"role_name\": \"Out " + suffix + "\"}", "$.id") + "\"}", "$.id");
        as(get(HOME), outsider).andExpect(status().isForbidden());
        // Copies are changed only here, not through the document API.
        as(post("/api/document/AppHome").contentType(MediaType.APPLICATION_JSON).content("{}"), ADMIN).andExpect(status().isForbidden());
    }

    @Test
    void desksOwnPageIsForEveryoneAndChangedByFew() throws Exception {
        String desk = "/api/system/apps/desk/home";
        String page = "{\"blocks\": [{\"fieldname\": \"apps\", \"type\": \"Apps\"}]}";
        as(get(desk), clerk).andExpect(status().isOk()).andExpect(jsonPath("$.level").value("APP"))
                .andExpect(jsonPath("$.page.blocks[0].settings.target").value("/desk/approvals"))
                .andExpect(jsonPath("$.page.blocks[?(@.type == 'Apps')]").isEmpty()).andExpect(jsonPath("$.can_design").value(false));
        // Design rights on one app do not reach the page everyone sees.
        String role = create("Role", "{\"role_name\": \"Designer " + suffix + "\"}", "$.id");
        create("RolePermission", "{\"role\": \"" + role + "\", \"module\": \"testapp\", \"has_access\": true, \"can_design\": true}", "$.id");
        String designer = "designer-" + suffix + "@example.org";
        create("User", "{\"email\": \"" + designer + "\", \"first_name\": \"D\", \"primary_role\": \"" + role + "\"}", "$.id");
        as(get(HOME), designer).andExpect(jsonPath("$.can_design").value(true));
        as(get(desk), designer).andExpect(jsonPath("$.can_design").value(false));
        for (String person : new String[] {clerk, designer}) {
            as(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put(desk).param("level", "SITE")
                    .contentType(MediaType.APPLICATION_JSON).content(page), person).andExpect(status().isForbidden());
        }
        as(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put(desk)
                .contentType(MediaType.APPLICATION_JSON).content(page), clerk).andExpect(status().isOk()).andExpect(jsonPath("$.level").value("USER"));
        as(get(desk), ADMIN).andExpect(jsonPath("$.can_design").value(true)).andExpect(jsonPath("$.can_ship").value(false));
    }

    @Test
    void baobabsOwnHomesShipWithItAndAreOpenToEveryone() throws Exception {
        as(get("/api/system/apps/users/home"), clerk).andExpect(status().isOk()).andExpect(jsonPath("$.level").value("APP"))
                .andExpect(jsonPath("$.page.blocks[0].settings.document").value("User"))
                .andExpect(jsonPath("$.page.blocks[1].settings.open").value("new"));
        as(get("/api/system/apps/notifications/home"), clerk).andExpect(status().isOk())
                .andExpect(jsonPath("$.page.blocks[0].settings.document").value("NotificationChannel"));
        as(get("/api/system/apps/jobs/home"), clerk).andExpect(status().isOk())
                .andExpect(jsonPath("$.page.blocks[0].settings.document").value("BackgroundJob"));
        as(get("/api/system/apps/build/home"), clerk).andExpect(status().isOk())
                .andExpect(jsonPath("$.page.blocks[0].settings.target").value("/desk/documents"));
        as(get("/api/system/apps/logs/home"), clerk).andExpect(status().isOk())
                .andExpect(jsonPath("$.page.blocks[0].settings.document").value("ExceptionLog"));
        // A record change reads as the record it changed, then its document type, who changed it and when; never an id.
        String task = create("Task", "{\"subject\": \"Changes " + suffix + "\"}", "$.id");
        as(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put("/api/document/Task/" + task)
                .contentType(MediaType.APPLICATION_JSON).content("{\"subject\": \"Changed " + suffix + "\"}"), ADMIN).andExpect(status().isOk());
        as(post("/api/system/apps/home/data").contentType(MediaType.APPLICATION_JSON).content(
                "{\"blocks\": [" + block("changes", "List", "Version", "\"limit\": \"20\"") + "]}"), ADMIN)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.changes.value[?(@.label == 'Changed " + suffix + "')].description", hasItem(containsString("Task · "))));
        // Two rows that read the same also say when each was last changed, so they can be told apart.
        create("Task", "{\"subject\": \"Twin " + suffix + "\"}", "$.id");
        create("Task", "{\"subject\": \"Twin " + suffix + "\"}", "$.id");
        String twins = "[{\"field\": \"subject\", \"op\": \"=\", \"value\": \"Twin " + suffix + "\"}]";
        as(post("/api/system/apps/home/data").contentType(MediaType.APPLICATION_JSON).content(
                "{\"blocks\": [" + block("twins", "List", "Task", "\"filters\": " + twins) + "]}"), ADMIN)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.twins.value[*].description", org.hamcrest.Matchers.everyItem(containsString("changed "))));
    }

    @Test
    void blocksAnswerFromWhatThePersonMayRead() throws Exception {
        String me = JsonPath.read(as(get("/api/document/User").param("filters", "[[\"email\",\"=\",\"" + clerk + "\"]]"), ADMIN)
                .andReturn().getResponse().getContentAsString(), "$[0].id");
        task("Late", "\"assigned_to\": \"" + me + "\", \"priority\": \"High\", \"due_date\": \"" + LocalDate.now().minusDays(1) + "\"");
        task("Later", "\"assigned_to\": \"" + me + "\", \"due_date\": \"" + LocalDate.now().plusDays(9) + "\"");
        task("Theirs", "\"due_date\": \"" + LocalDate.now().minusDays(1) + "\"");
        String mine = "[\"assigned_to\", \"=\", \"@me\"]";

        as(post("/api/system/apps/home/data").contentType(MediaType.APPLICATION_JSON).content("{\"blocks\": ["
                + block("mine", "Number", "Task", "\"filters\": [" + mine + "]") + ","
                + block("late", "Number", "Task", "\"filters\": [" + mine + ", [\"due_date\", \"<\", \"@today\"]]") + ","
                + block("soon", "Number", "Task", "\"filters\": [" + mine + ", [\"due_date\", \"<=\", \"@today+9\"]]") + ","
                + block("next", "List", "Task", "\"filters\": [" + mine + "], \"order_by\": \"due_date\", \"limit\": 1, \"show\": \"due_date\", \"badge\": \"priority\"") + ","
                + block("rows", "Number", "Task", "\"filters\": [{\"field\": \"assigned_to\", \"value\": \"@me\"}, "
                        + "{\"field\": \"subject\", \"op\": \"like\", \"value\": \"late\"}, {\"field\": \"priority\", \"op\": \"in\", \"value\": \"High, Low\"}]") + ","
                + block("projects", "Number", "Project", "\"filters\": []") + ","
                + block("wrong", "Number", "Task", "\"sum\": \"subject\"") + ","
                + block("unknown", "Number", "Nothing", "\"filters\": []") + ","
                + "{\"fieldname\": \"rate\", \"type\": \"Number\", \"settings\": {}}]}"), clerk)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.mine.value").value(2))
                .andExpect(jsonPath("$.late.value").value(1))
                .andExpect(jsonPath("$.soon.value").value(2))
                .andExpect(jsonPath("$.rows.value").value(1))
                .andExpect(jsonPath("$.next.value", hasSize(1)))
                .andExpect(jsonPath("$.next.value[0].label").value("Late " + suffix))
                .andExpect(jsonPath("$.next.value[0].badge").value("High"))
                .andExpect(jsonPath("$.next.value[0].description").value(LocalDate.now().minusDays(1).format(java.time.format.DateTimeFormatter.ofPattern("d MMM yyyy", java.util.Locale.ENGLISH))))
                .andExpect(jsonPath("$.projects.error", containsString("access")))
                .andExpect(jsonPath("$.projects.denied").value(true))
                .andExpect(jsonPath("$.wrong.error").exists())
                .andExpect(jsonPath("$.wrong.denied").doesNotExist())
                .andExpect(jsonPath("$.unknown.error").exists())
                .andExpect(jsonPath("$.rate").doesNotExist());

        // A new task counts at once: the number's cache key moves on with each committed change of the type.
        task("Fresh", "\"assigned_to\": \"" + me + "\"");
        as(post("/api/system/apps/home/data").contentType(MediaType.APPLICATION_JSON).content("{\"blocks\": ["
                + block("mine", "Number", "Task", "\"filters\": [" + mine + "]") + "]}"), clerk)
                .andExpect(jsonPath("$.mine.value").value(3));
        String fresh = JsonPath.read(as(get("/api/document/Task").param("filters", "[[\"subject\", \"=\", \"Fresh " + suffix + "\"]]"), ADMIN)
                .andReturn().getResponse().getContentAsString(), "$[0].id");
        as(delete("/api/document/Task/" + fresh), ADMIN).andExpect(status().is2xxSuccessful());
        as(post("/api/system/apps/home/data").contentType(MediaType.APPLICATION_JSON).content("{\"blocks\": ["
                + block("mine", "Number", "Task", "\"filters\": [" + mine + "]") + "]}"), clerk)
                .andExpect(jsonPath("$.mine.value").value(2));

        // The same words work in an ordinary list, so a number can open the records behind it.
        as(get("/api/document/Task").param("filters", "[" + mine + "]"), clerk).andExpect(jsonPath("$", hasSize(2)));
        as(get("/api/document/Task").param("filters", "[[\"owner\", \"=\", \"@me\"]]"), clerk).andExpect(jsonPath("$", hasSize(0)));
    }

    @Test
    void manyChangesSendOneMessageThatNamesOnlyTheType() throws Exception {
        Thread.sleep(1500);
        clearInvocations(publisher);
        for (int i = 0; i < 5; i++) task("Burst " + i, "\"priority\": \"Low\"");
        verify(publisher, timeout(5000).times(1)).publishToTenant(eq("default"), any(), argThat(this::tasksChanged));

        clearInvocations(publisher);
        TenantContext.runAs(new TenantExecution("default", ADMIN, Set.of(BaobabSecurityService.ROLE_SYSTEM_MANAGER), true), () ->
                transactions.executeWithoutResult(status -> {
                    Baobab.realtime().changed("Task");
                    status.setRollbackOnly();
                }));
        verify(publisher, after(1500).never()).publishToTenant(any(), any(), argThat(this::tasksChanged));
    }

    private boolean tasksChanged(RealtimeMessage message) {
        return message != null && RealtimeDestinations.DOCUMENTS_CHANGED.equals(message.category()) && "Task".equals(message.documentType())
                && message.documentName() == null && (message.payload() == null || message.payload().isEmpty());
    }

    private static String block(String name, String type, String document, String settings) {
        return "{\"fieldname\": \"" + name + "\", \"type\": \"" + type + "\", \"settings\": {\"document\": \"" + document + "\", " + settings + "}}";
    }

    private void task(String subject, String more) throws Exception {
        create("Task", "{\"subject\": \"" + subject + " " + suffix + "\", " + more + "}", "$.id");
    }

    private String create(String type, String body, String read) throws Exception {
        return JsonPath.read(as(post("/api/document/" + type).contentType(MediaType.APPLICATION_JSON).content(body), ADMIN)
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString(), read);
    }

    private ResultActions save(String level, String title, String block, String actor) throws Exception {
        return as(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put(HOME).param("level", level).contentType(MediaType.APPLICATION_JSON)
                .content("{\"title\": \"" + title + "\", \"blocks\": [" + block + "]}"), actor);
    }

    private ResultActions put(String actor, String page) throws Exception {
        return as(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put(HOME)
                .contentType(MediaType.APPLICATION_JSON).content(page), actor);
    }

    private ResultActions as(AbstractMockHttpServletRequestBuilder<?> request, String actor) throws Exception {
        return mvc.perform(request.header("X-Baobab-Tenant", "default").header("X-Baobab-Actor", actor));
    }
}
