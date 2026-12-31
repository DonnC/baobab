package com.baobab.server.notification;

import com.baobab.core.cache.BaobabCaches;
import com.baobab.core.exception.BaobabNotificationException;
import com.baobab.core.notification.DeskLinks;
import com.baobab.core.notification.NotificationOutcome;
import com.baobab.core.notification.NotificationStatus;
import com.baobab.core.notification.Recipient;
import com.baobab.core.security.TenantContext;
import com.baobab.core.utils.BaobabConstants;
import com.baobab.core.persistence.BaobabDB;
import com.baobab.server.BaobabServerApplication;
import tools.jackson.databind.ObjectMapper;
import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.time.Duration;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import com.baobab.core.service.BaobabExceptionLogger;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Templates give events their wording; rules send notifications when documents change or a date comes near. */
@SpringBootTest(classes = BaobabServerApplication.class, properties = "baobab.notifications.sweep-interval-ms=3600000")
@AutoConfigureMockMvc
@ActiveProfiles("test")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class NotificationRulesIntegrationTest {

    private static final String TENANT = "tenant-alpha";
    private static final String ADMIN = "admin@baobab.local";
    private static final ObjectMapper JSON = tools.jackson.databind.json.JsonMapper.builderWithJackson2Defaults().build();

    @Autowired private MockMvc mvc;
    @Autowired private NotificationService notifications;
    @Autowired private NotificationDispatcher dispatcher;
    @Autowired private NotificationRules rules;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private BaobabDB db;
    @Autowired private BaobabCaches cache;
    @Autowired private com.baobab.core.service.DocumentService<com.baobab.core.document.BaobabDocument> documents;
    @Autowired private BaobabExceptionLogger exceptionLogger;

    @BeforeEach
    void clearCache() {
        system(() -> {
            cache.workspace(BaobabConstants.CacheRegions.DOCUMENTS).clear();
            return null;
        });
    }

    @Test
    void anEventUsesItsTemplateForTheChannelOrForEveryChannel() throws Exception {
        String event = "order.shipped." + suffix();
        create("NotificationTemplate", Map.of("template_name", "Shipped " + suffix(), "event", event,
                "subject", "Order {{ data.order }} shipped", "body", "<p>On its way</p>"));
        create("NotificationTemplate", Map.of("template_name", "Shipped inbox " + suffix(), "event", event, "channel_type", "system",
                "subject", "Your order {{ data.order }} is on its way"));

        NotificationOutcome outcome = system(() -> notifications.notify(event).to(Recipient.user(ADMIN)).data("order", "SO-9").sendNow());
        assertThat(outcome.status()).isEqualTo(NotificationStatus.SENT);
        assertThat(inboxTitles()).contains("Your order SO-9 is on its way");
    }

    @Test
    void freeMarkerTemplatesEscapeHtmlAndCannotReachJava() throws Exception {
        String rich = "Rich " + suffix();
        create("NotificationTemplate", Map.of("template_name", rich, "engine", "freemarker",
                "subject", "<#if data.count gt 1>${data.count} items<#else>One item</#if> for ${recipient.email}",
                "body", "<ul><#list data.items as item><li>${item}</li></#list></ul>"));
        NotificationOutcome sent = system(() -> notifications.notification().template(rich).to(Recipient.user(ADMIN))
                .data("count", 2).data("items", List.of("<b>bolts</b>", "nuts")).sendNow());
        assertThat(sent.status()).isEqualTo(NotificationStatus.SENT);
        String inbox = as(get("/api/notifications/inbox?limit=100")).andReturn().getResponse().getContentAsString();
        List<String> messages = JsonPath.read(inbox, "$.items[?(@.title == '2 items for " + ADMIN + "')].message");
        // Escaped in the HTML body, then stored as plain text for the inbox.
        assertThat(messages).singleElement().satisfies(message -> assertThat(message).contains("<b>bolts</b>").doesNotContain("<li>"));

        // Creating Java objects is refused when the template runs, and only this notification's delivery fails.
        String unsafe = "Unsafe " + suffix();
        create("NotificationTemplate", Map.of("template_name", unsafe, "engine", "freemarker",
                "subject", "${\"freemarker.template.utility.Execute\"?new()(\"id\")}"));
        NotificationOutcome refused = system(() -> notifications.notification().template(unsafe).to(Recipient.user(ADMIN)).sendNow());
        assertThat(refused.status()).isEqualTo(NotificationStatus.FAILED);
        assertThat(refused.deliveries()).singleElement().satisfies(delivery -> assertThat(delivery.error()).contains("FreeMarker"));

        // A template that does not compile cannot be saved.
        as(post("/api/document/NotificationTemplate").contentType(MediaType.APPLICATION_JSON)
                .content(JSON.writeValueAsString(Map.of("template_name", "Broken " + suffix(), "engine", "freemarker", "subject", "<#if>"))))
                .andExpect(status().is4xxClientError());
    }

    @Test
    void aScheduledNotificationWaitsAndLinksMustBeSafe() {
        String name = system(() -> notifications.notification().subject("Later " + suffix()).to(Recipient.user(ADMIN))
                .after(Duration.ofHours(1)).send());
        NotificationOutcome waiting = system(() -> notifications.outcome(name));
        assertThat(waiting.status()).isEqualTo(NotificationStatus.QUEUED);
        String delivery = waiting.deliveries().get(0).name();
        system(() -> {
            dispatcher.dispatch(delivery);
            return null;
        });
        assertThat(jdbc.queryForObject("SELECT status FROM " + db.table("NotificationDelivery") + " WHERE name = ?", String.class, delivery))
                .isEqualTo(NotificationStatus.QUEUED);

        assertThatThrownBy(() -> system(() -> notifications.notification().subject("x").to(Recipient.user(ADMIN))
                .link("javascript:alert(1)").send())).isInstanceOf(BaobabNotificationException.class);
        assertThatThrownBy(() -> system(() -> notifications.notification().subject("x").to(Recipient.user(ADMIN))
                .after(Duration.ofMinutes(5)).sendNow())).isInstanceOf(BaobabNotificationException.class);
        assertThat(DeskLinks.list("Task", Map.of("status", "Open"))).startsWith("/desk/app/Task?filters=");
        assertThat(DeskLinks.document("Task", "TSK 1")).isEqualTo("/desk/app/Task/TSK%201");
        assertThat(DeskLinks.allowed("//evil.example")).isFalse();
        assertThat(DeskLinks.allowed("https://example.org/a")).isTrue();
    }

    @Test
    void rulesSendOnNewRecordsValueChangesAndDeletesWhenConditionsHold() throws Exception {
        String tag = suffix();
        String adminId = JsonPath.read(as(get("/api/document/User/" + ADMIN)).andReturn().getResponse().getContentAsString(), "$.id");
        rule("New " + tag, Map.of("trigger_type", "New", "recipients", "field:assigned_to",
                "conditions", "[[\"subject\", \"like\", \"" + tag + "\"]]", "subject", "New task {{ doc.subject }}"));
        rule("Changed " + tag, Map.of("trigger_type", "Value change", "field", "description",
                "conditions", "[[\"subject\", \"like\", \"Urgent " + tag + "\"]]", "recipients", "user:" + ADMIN,
                "subject", "Description changed on {{ doc.subject }}"));
        rule("Deleted " + tag, Map.of("trigger_type", "Delete", "recipients", "user:" + ADMIN,
                "conditions", "[[\"subject\", \"like\", \"" + tag + "\"]]", "subject", "Deleted {{ doc.subject }}"));

        String urgent = task(Map.of("subject", "Urgent " + tag, "assigned_to", adminId));
        String calm = task(Map.of("subject", "Calm " + tag));
        as(put("/api/document/Task/" + urgent).contentType(MediaType.APPLICATION_JSON).content("{\"description\": \"now\"}"))
                .andExpect(status().isOk());
        as(put("/api/document/Task/" + calm).contentType(MediaType.APPLICATION_JSON).content("{\"description\": \"later\"}"))
                .andExpect(status().isOk());
        as(delete("/api/document/Task/" + calm)).andExpect(status().is2xxSuccessful());

        assertThat(recorded("New task Urgent " + tag)).isEqualTo(1);
        assertThat(recorded("New task Calm " + tag)).isZero();   // nobody is assigned: no recipient, nothing queued
        assertThat(recorded("Description changed on Urgent " + tag)).isEqualTo(1);
        assertThat(recorded("Description changed on Calm " + tag)).isZero();
        assertThat(recorded("Deleted Calm " + tag)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT action_url FROM " + db.table("Notification") + " WHERE subject = ?", String.class, "New task Urgent " + tag))
                .isEqualTo("/desk/app/Task/" + urgent);
    }

    @Test
    void dateRulesSendOncePerRecordAndDay() throws Exception {
        String tag = suffix();
        LocalDate today = LocalDate.now();
        rule("Due " + tag, Map.of("trigger_type", "Days before", "field", "due_date", "days", 2,
                "conditions", "[[\"subject\", \"like\", \"" + tag + "\"]]", "recipients", "user:" + ADMIN,
                "subject", "Due soon: {{ doc.subject }}"));
        task(Map.of("subject", "Report " + tag, "due_date", today.plusDays(2).toString()));
        task(Map.of("subject", "Later " + tag, "due_date", today.plusDays(5).toString()));

        system(() -> {
            rules.runDateRules(today);
            rules.runDateRules(today);
            return null;
        });
        assertThat(recorded("Due soon: Report " + tag)).isEqualTo(1);
        assertThat(recorded("Due soon: Later " + tag)).isZero();
    }

    @Test
    void rulesAreCheckedWhenSaved() throws Exception {
        as(post("/api/document/NotificationRule").contentType(MediaType.APPLICATION_JSON).content(JSON.writeValueAsString(Map.of(
                "rule_name", "Bad " + suffix(), "document_type", "Task", "trigger_type", "Days before", "field", "subject",
                "recipients", "owner", "subject", "x")))).andExpect(status().is4xxClientError());
        as(post("/api/document/NotificationRule").contentType(MediaType.APPLICATION_JSON).content(JSON.writeValueAsString(Map.of(
                "rule_name", "Bad " + suffix(), "document_type", "Task", "recipients", "carrier pigeon:me", "subject", "x"))))
                .andExpect(status().is4xxClientError());
        // An administrator, who has the Send full printouts right, may print a rule's printout as the workspace.
        as(post("/api/document/NotificationRule").contentType(MediaType.APPLICATION_JSON).content(JSON.writeValueAsString(Map.of(
                "rule_name", "Full " + suffix(), "document_type", "Task", "recipients", "owner", "subject", "x",
                "attach_printout", 1, "printout_as", "The workspace"))))
                .andExpect(status().isCreated());
        // A printout layout must be one of the rule's own document's Print Layouts.
        as(post("/api/document/NotificationRule").contentType(MediaType.APPLICATION_JSON).content(JSON.writeValueAsString(Map.of(
                "rule_name", "Bad " + suffix(), "document_type", "Task", "recipients", "owner", "subject", "x",
                "attach_printout", 1, "printout_layout", "00000000-0000-0000-0000-000000000000"))))
                .andExpect(status().is4xxClientError());
        as(get("/api/notifications/options")).andExpect(status().isOk())
                .andExpect(jsonPath("$.channel_types[0].type").value("system"))
                .andExpect(jsonPath("$.channel_types[?(@.type == 'email')].providers[*].provider").value(org.hamcrest.Matchers.contains("smtp", "http")))
                .andExpect(jsonPath("$.channel_types[?(@.type == 'phone')].label").value("Phone"))
                .andExpect(jsonPath("$.channel_types[?(@.type == 'email')].providers[?(@.provider == 'smtp')].label").value(org.hamcrest.Matchers.hasItem("SMTP")))
                .andExpect(jsonPath("$.channel_types[?(@.type == 'email')].providers[?(@.provider == 'smtp')].settings_example")
                        .value(org.hamcrest.Matchers.hasItem(org.hamcrest.Matchers.containsString("\"host\""))))
                .andExpect(jsonPath("$.channel_types[?(@.type == 'phone')].providers[?(@.provider == 'http')].settings_example")
                        .value(org.hamcrest.Matchers.hasItem(org.hamcrest.Matchers.containsString("{{ text }}"))))
                .andExpect(jsonPath("$.document_types[?(@.name == 'Task')].label").value("Task"))
                .andExpect(jsonPath("$.events[?(@.name == 'baobab.job.failed')].label").value("Background job failed"));
    }

    @Test
    void theFrameworkShipsDefaultTemplatesAndRulesThatWork() throws Exception {
        as(get("/api/document/NotificationTemplate/{name}", "Password changed")).andExpect(status().isOk())
                .andExpect(jsonPath("$.event").value(com.baobab.core.notification.SystemEvents.PASSWORD_CHANGED));
        as(get("/api/document/NotificationTemplate/{name}", "Background job failed")).andExpect(status().isOk());
        as(get("/api/document/NotificationRule/{name}", "Branding changed")).andExpect(status().isOk())
                .andExpect(jsonPath("$.channels").value(org.hamcrest.Matchers.contains("system")));
        as(get("/api/document/NotificationRule/{name}", "Welcome new users")).andExpect(status().isOk())
                .andExpect(jsonPath("$.enabled").value(true));

        int before = jdbc.queryForObject("SELECT COUNT(*) FROM " + db.table("Notification") + " WHERE subject LIKE 'Welcome, %'", Integer.class);
        create("User", Map.of("email", "welcome-" + suffix() + "@example.org", "first_name", "Wanda", "last_name", "Tester"));
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM " + db.table("Notification") + " WHERE subject LIKE 'Welcome, %'", Integer.class))
                .isEqualTo(before + 1);
    }

    @Test
    void administratorsHearOfNewAppsAndOfEachNewErrorOnce() throws Exception {
        String app = "demo" + suffix();
        system(() -> {
            com.baobab.core.document.GenericDocument event = new com.baobab.core.document.GenericDocument();
            documents.hydrateDocument(BaobabConstants.Resources.INSTALLED_APP_EVENT, event, Map.of(
                    "event_key", app + ":installed", "app_id", app, "artifact_id", app + "-app",
                    "event_type", BaobabConstants.InstalledAppEvents.INSTALLED, "source", "test"));
            return documents.insert(BaobabConstants.Resources.INSTALLED_APP_EVENT, event);
        });
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM " + db.table("Notification") + " WHERE subject = ?", Integer.class,
                app + " was installed")).isEqualTo(1);

        String title = "Ledger sync broke " + suffix();
        for (int attempt = 0; attempt < 3; attempt++) {
            system(() -> exceptionLogger.logSync(BaobabExceptionLogger.ExceptionLogCommand.builder(title)
                    .source("test").level("ERROR").message("connection refused").build()));
        }
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM " + db.table("Notification") + " WHERE subject = ?", Integer.class,
                "Error: " + title)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT action_url FROM " + db.table("Notification") + " WHERE subject = ?", String.class,
                "Error: " + title)).startsWith("/desk/app/ExceptionLog/");
    }

    @Test
    void ruleChannelsAreAListWhateverShapeTheyArriveIn() throws Exception {
        String fromText = "Channels text " + suffix();
        rule(fromText, Map.of("trigger_type", "New", "recipients", "owner", "subject", "x", "channels", "system, email"));
        as(get("/api/document/NotificationRule/" + fromText)).andExpect(status().isOk())
                .andExpect(jsonPath("$.channels").value(org.hamcrest.Matchers.contains("system", "email")));
        String fromList = "Channels list " + suffix();
        rule(fromList, Map.of("trigger_type", "New", "recipients", "owner", "subject", "x", "channels", List.of("email", "email", "system")));
        as(get("/api/document/NotificationRule/" + fromList)).andExpect(status().isOk())
                .andExpect(jsonPath("$.channels").value(org.hamcrest.Matchers.contains("email", "system")));
        as(post("/api/document/NotificationRule").contentType(MediaType.APPLICATION_JSON).content(JSON.writeValueAsString(Map.of(
                "rule_name", "Bad " + suffix(), "document_type", "Task", "recipients", "owner", "subject", "x",
                "channels", List.of("in_app"))))).andExpect(status().is4xxClientError());
    }

    @Test
    void textLongerThanItsColumnIsRefusedByName() throws Exception {
        as(post("/api/document/NotificationRule").contentType(MediaType.APPLICATION_JSON).content(JSON.writeValueAsString(Map.of(
                "rule_name", "x".repeat(300), "document_type", "Task", "recipients", "owner", "subject", "x"))))
                .andExpect(status().is4xxClientError())
                .andExpect(content().string(org.hamcrest.Matchers.containsString("Name can hold at most 255 characters (300 given).")));
    }

    private int recorded(String subject) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM " + db.table("Notification") + " WHERE subject = ? AND status <> ?", Integer.class,
                subject, NotificationStatus.SUPPRESSED);
    }

    private List<String> inboxTitles() {
        return jdbc.queryForList("SELECT title FROM " + db.table("UserNotification") + " WHERE owner = ?", String.class, ADMIN);
    }

    private void rule(String name, Map<String, Object> values) throws Exception {
        Map<String, Object> body = new LinkedHashMap<>(values);
        body.put("rule_name", name);
        body.put("document_type", "Task");
        create("NotificationRule", body);
    }

    private String task(Map<String, Object> values) throws Exception {
        Map<String, Object> body = new LinkedHashMap<>(values);
        body.putIfAbsent("status", "Open");
        body.putIfAbsent("priority", "Medium");
        return JsonPath.read(create("Task", body), "$.name");
    }

    private String create(String type, Map<String, ?> values) throws Exception {
        return as(post("/api/document/" + type).contentType(MediaType.APPLICATION_JSON).content(JSON.writeValueAsString(values)))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
    }

    private static <T> T system(Supplier<T> work) {
        return TenantContext.callAs(TenantContext.system(TENANT), work);
    }

    private static String suffix() {
        return UUID.randomUUID().toString().substring(0, 8);
    }

    private ResultActions as(MockHttpServletRequestBuilder request) throws Exception {
        return mvc.perform(request.header("X-Baobab-Tenant", TENANT).header("X-Baobab-Actor", ADMIN));
    }
}
