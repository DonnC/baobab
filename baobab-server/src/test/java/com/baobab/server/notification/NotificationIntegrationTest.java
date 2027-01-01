package com.baobab.server.notification;

import com.baobab.core.cache.BaobabCaches;
import com.baobab.core.document.NotificationChannel;
import com.baobab.core.notification.ChannelAttachment;
import com.baobab.core.notification.NotificationOutcome;
import com.baobab.core.notification.NotificationStatus;
import com.baobab.core.notification.Recipient;
import com.baobab.core.security.TenantContext;
import com.baobab.core.utils.BaobabConstants;
import com.baobab.core.persistence.BaobabDB;
import com.baobab.server.BaobabServerApplication;
import com.jayway.jsonpath.JsonPath;
import com.sun.net.httpserver.HttpServer;
import jakarta.mail.Session;
import jakarta.mail.internet.MimeMessage;
import java.io.ByteArrayOutputStream;
import java.sql.Timestamp;
import java.time.Duration;
import java.util.Base64;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.support.TransactionTemplate;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Notifications are recorded with the change that caused them, then delivered per channel and recipient. */
@SpringBootTest(classes = BaobabServerApplication.class, properties = {
        "baobab.notifications.http.allow-private-addresses=true",
        "baobab.notifications.max-attempts=2",
        "baobab.notifications.sweep-interval-ms=3600000"})
@AutoConfigureMockMvc
@Import(NotificationIntegrationTest.Mail.class)
@ActiveProfiles("test")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class NotificationIntegrationTest {

    private static final String TENANT = "tenant-alpha";
    private static final String ADMIN = "admin@baobab.local";
    private static final String DEVELOPER = "developer@baobab.local";

    private static final List<MimeMessage> MAIL = new CopyOnWriteArrayList<>();
    private static final List<Map<String, String>> HOOKS = new CopyOnWriteArrayList<>();
    private static final AtomicInteger HOOK_STATUS = new AtomicInteger(200);
    private static final AtomicReference<Runnable> SLOW = new AtomicReference<>(() -> { });
    private static HttpServer hookServer;

    @Autowired private MockMvc mvc;
    @Autowired private NotificationService notifications;
    @Autowired private NotificationDispatcher dispatcher;
    @Autowired private NotificationChannelService channelRecords;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private PhoneChannelUpgrade phoneUpgrade;
    @Autowired private BaobabDB db;
    @Autowired private TransactionTemplate transactions;
    @Autowired private BaobabCaches cache;

    @TestConfiguration
    static class Mail {
        @Bean
        SmtpEmailChannel.MailSenders testMailSenders() {
            return settings -> {
                JavaMailSender sender = mock(JavaMailSender.class);
                when(sender.createMimeMessage()).thenAnswer(call -> new MimeMessage(Session.getInstance(new Properties())));
                doAnswer(call -> MAIL.add(call.getArgument(0))).when(sender).send(any(MimeMessage.class));
                return sender;
            };
        }
    }

    @BeforeAll
    static void startHookServer() throws Exception {
        hookServer = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        hookServer.createContext("/hook", exchange -> {
            String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            HOOKS.add(Map.of("body", body,
                    "signature", String.valueOf(exchange.getRequestHeaders().getFirst("X-Baobab-Signature")),
                    "event", String.valueOf(exchange.getRequestHeaders().getFirst("X-Baobab-Event"))));
            exchange.sendResponseHeaders(HOOK_STATUS.get(), -1);
            exchange.close();
        });
        hookServer.createContext("/slow", exchange -> {
            HOOKS.add(Map.of("path", "/slow"));
            SLOW.get().run();
            exchange.sendResponseHeaders(200, -1);
            exchange.close();
        });
        hookServer.setExecutor(Executors.newCachedThreadPool());
        hookServer.createContext("/gateway", exchange -> {
            String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            HOOKS.add(Map.of("body", body, "path", exchange.getRequestURI().toString(),
                    "auth", String.valueOf(exchange.getRequestHeaders().getFirst("Authorization")),
                    "type", String.valueOf(exchange.getRequestHeaders().getFirst("Content-Type"))));
            byte[] answer = "{\"success\": true, \"message_ids\": [\"msg-42\"]}".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(HOOK_STATUS.get(), answer.length);
            exchange.getResponseBody().write(answer);
            exchange.close();
        });
        hookServer.start();
    }

    @AfterAll
    static void stopHookServer() {
        hookServer.stop(0);
    }

    @BeforeEach
    void reset() {
        MAIL.clear();
        HOOKS.clear();
        HOOK_STATUS.set(200);
        system(() -> {
            cache.workspace(BaobabConstants.CacheRegions.DOCUMENTS).clear();
            return null;
        });
    }

    @Test
    void peopleAndRolesToSendToAreFoundByName() throws Exception {
        as(get("/api/notifications/recipients").param("q", "developer@"), ADMIN).andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].id").value(DEVELOPER));
        String found = as(get("/api/notifications/recipients").param("q", "a").param("limit", "50"), ADMIN).andReturn().getResponse().getContentAsString();
        List<String> roles = JsonPath.read(found, "$.items[?(@.description == 'Role')].id");
        assertThat(roles).isNotEmpty().allMatch(id -> id.startsWith("role:"));
        as(post("/api/notifications").contentType(MediaType.APPLICATION_JSON)
                .content("{\"subject\":\"Hello\",\"text\":\"Hi\",\"channels\":[\"system\"],\"recipients\":[\"" + roles.getFirst() + "\"]}"), ADMIN)
                .andExpect(status().isAccepted());
    }

    @Test
    void anInAppNotificationReachesOnlyItsRecipientsInbox() throws Exception {
        String subject = "Roof job " + suffix();
        NotificationOutcome outcome = system(() -> notifications.notify("job.assigned")
                .to(Recipient.user(ADMIN)).subject(subject).body("<p>Please look at {{ data.site }}</p>")
                .data("site", "Plot 7").sendNow());
        assertThat(outcome.status()).isEqualTo(NotificationStatus.SENT);
        assertThat(outcome.deliveries()).singleElement().satisfies(delivery -> {
            assertThat(delivery.channelType()).isEqualTo("system");
            assertThat(delivery.status()).isEqualTo(NotificationStatus.SENT);
        });

        String inbox = as(get("/api/notifications/inbox?unread=true"), ADMIN).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        List<String> names = JsonPath.read(inbox, "$.items[?(@.title == '" + subject + "')].name");
        assertThat(names).hasSize(1);
        assertThat(JsonPath.<List<String>>read(inbox, "$.items[?(@.title == '" + subject + "')].message"))
                .containsExactly("Please look at Plot 7");
        int unread = JsonPath.read(inbox, "$.unread");
        assertThat(unread).isPositive();
        String item = names.get(0);

        // Someone else can neither see nor change it, through the inbox or the generic document API.
        String theirs = as(get("/api/notifications/inbox"), DEVELOPER).andReturn().getResponse().getContentAsString();
        assertThat(JsonPath.<List<Object>>read(theirs, "$.items[?(@.title == '" + subject + "')]")).isEmpty();
        as(post("/api/notifications/inbox/" + item + "/read"), DEVELOPER).andExpect(status().isNotFound());
        as(get("/api/document/UserNotification/" + item), DEVELOPER).andExpect(status().isNotFound());

        as(post("/api/notifications/inbox/" + item + "/read"), ADMIN).andExpect(status().isOk())
                .andExpect(jsonPath("$.read").value(true));
        as(get("/api/notifications/inbox?unread=true"), ADMIN)
                .andExpect(jsonPath("$.unread").value(unread - 1));
        as(post("/api/notifications/inbox/" + item + "/dismiss"), ADMIN).andExpect(status().isNoContent());
        String after = as(get("/api/notifications/inbox"), ADMIN).andReturn().getResponse().getContentAsString();
        assertThat(JsonPath.<List<Object>>read(after, "$.items[?(@.title == '" + subject + "')]")).isEmpty();

        system(() -> notifications.notify("job.assigned").to(Recipient.user(ADMIN)).subject(subject + " again").sendNow());
        as(post("/api/notifications/inbox/read-all"), ADMIN).andExpect(status().isOk());
        as(get("/api/notifications/inbox?unread=true"), ADMIN).andExpect(jsonPath("$.unread").value(0));
    }

    @Test
    void sendingNeedsTheSendActionAndOutsideChannelsNeedSendExternal() throws Exception {
        String clerkRole = createRole("Notice Clerk " + suffix());
        grant(clerkRole, "\"has_read\": true");
        String clerk = createUser("clerk-" + suffix(), clerkRole);
        String inApp = "{\"subject\": \"Hello\", \"recipients\": [\"" + ADMIN + "\"]}";

        as(post("/api/notifications").contentType(MediaType.APPLICATION_JSON).content(inApp), clerk)
                .andExpect(status().isForbidden());

        String senderRole = createRole("Notice Sender " + suffix());
        grant(senderRole, "\"has_read\": true, \"actions\": \"send\"");
        String sender = createUser("sender-" + suffix(), senderRole);
        as(post("/api/notifications").contentType(MediaType.APPLICATION_JSON).content(inApp), sender)
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.notification").isNotEmpty());
        as(post("/api/notifications").contentType(MediaType.APPLICATION_JSON)
                .content("{\"subject\": \"Hello\", \"channels\": [\"email\"], \"recipients\": [\"" + ADMIN + "\"]}"), sender)
                .andExpect(status().isForbidden());
        as(post("/api/notifications").contentType(MediaType.APPLICATION_JSON)
                .content("{\"subject\": \"Hello\", \"recipients\": [{\"kind\": \"email\", \"value\": \"someone@example.org\"}]}"), sender)
                .andExpect(status().isForbidden());

        // Notification records are evidence: nobody creates them through the generic document API.
        as(post("/api/document/Notification").contentType(MediaType.APPLICATION_JSON).content("{\"subject\": \"Forged\"}"), ADMIN)
                .andExpect(status().is4xxClientError());
    }

    @Test
    void aRepeatedKeyIsSuppressedWithinItsWindow() {
        String key = "invoice-overdue-" + suffix();
        NotificationOutcome first = system(() -> notifications.notify("invoice.overdue").to(Recipient.user(ADMIN))
                .subject("Overdue").key(key).sendNow());
        NotificationOutcome second = system(() -> notifications.notify("invoice.overdue").to(Recipient.user(ADMIN))
                .subject("Overdue").key(key).sendNow());
        assertThat(first.status()).isEqualTo(NotificationStatus.SENT);
        assertThat(second.status()).isEqualTo(NotificationStatus.SUPPRESSED);
        assertThat(second.deliveries()).isEmpty();
    }

    @Test
    void aRolledBackChangeSendsNothing() {
        String subject = "Never sent " + suffix();
        TenantContext.runAs(TenantContext.system(TENANT), () -> transactions.executeWithoutResult(status -> {
            notifications.notify("job.assigned").to(Recipient.user(ADMIN)).subject(subject).send();
            status.setRollbackOnly();
        }));
        Integer recorded = jdbc.queryForObject("SELECT COUNT(*) FROM " + db.table("Notification") + " WHERE subject = ?", Integer.class, subject);
        Integer inbox = jdbc.queryForObject("SELECT COUNT(*) FROM " + db.table("UserNotification") + " WHERE title = ?", Integer.class, subject);
        assertThat(recorded).isZero();
        assertThat(inbox).isZero();
    }

    @Test
    void storedSmsAndWhatsAppSettingsMoveToThePhoneType() {
        String name = "Old texts " + suffix();
        system(() -> channelRecords.insert(BaobabConstants.Resources.NOTIFICATION_CHANNEL, channel(name, "email", "http", "{\"url\": \"https://texts.example.org/send\"}", null)));
        String custom = "Gateway " + suffix();
        system(() -> channelRecords.insert(BaobabConstants.Resources.NOTIFICATION_CHANNEL, channel(custom, "email", "http", "{\"url\": \"https://texts.example.org/send\"}", null)));
        jdbc.update("UPDATE " + db.table("NotificationChannel") + " SET channel_type = 'whatsapp', is_default = FALSE WHERE channel_name = ?", name);
        jdbc.update("UPDATE " + db.table("NotificationChannel") + " SET channel_type = 'sms-gateway', is_default = FALSE WHERE channel_name = ?", custom);
        phoneUpgrade.move();
        assertThat(jdbc.queryForObject("SELECT channel_type FROM " + db.table("NotificationChannel") + " WHERE channel_name = ?", String.class, name)).isEqualTo("phone");
        // Only whole names move; a custom type that merely contains "sms" is kept.
        assertThat(jdbc.queryForObject("SELECT channel_type FROM " + db.table("NotificationChannel") + " WHERE channel_name = ?", String.class, custom)).isEqualTo("sms-gateway");
        // Startup already recorded the move, so running it again at a later start changes nothing.
        jdbc.update("UPDATE " + db.table("NotificationChannel") + " SET channel_type = 'sms' WHERE channel_name = ?", name);
        phoneUpgrade.run();
        assertThat(jdbc.queryForObject("SELECT channel_type FROM " + db.table("NotificationChannel") + " WHERE channel_name = ?", String.class, name)).isEqualTo("sms");
        jdbc.update("DELETE FROM " + db.table("NotificationChannel") + " WHERE channel_name IN (?, ?)", name, custom);
    }

    @Test
    void emailGoesThroughTheDefaultSmtpChannelAndUnconfiguredChannelsFail() throws Exception {
        String suffix = suffix();
        system(() -> channelRecords.insert(BaobabConstants.Resources.NOTIFICATION_CHANNEL, channel("Mail-" + suffix, "email", "smtp",
                "{\"host\": \"mail.example.org\", \"from\": \"desk@example.org\", \"from_name\": \"Desk\"}", null)));

        NotificationOutcome outcome = system(() -> notifications.notification().channels("email", "whatsapp")
                .to(Recipient.email("ann@example.org"))
                .subject("Welcome {{ recipient.email }}").body("<p>Hi &amp; welcome</p>").sendNow());

        assertThat(outcome.status()).isEqualTo(NotificationStatus.PARTLY_SENT);
        assertThat(outcome.deliveries()).anySatisfy(delivery -> {
            assertThat(delivery.channelType()).isEqualTo("email");
            assertThat(delivery.status()).isEqualTo(NotificationStatus.SENT);
            assertThat(delivery.address()).isEqualTo("ann@example.org");
        });
        assertThat(outcome.deliveries()).anySatisfy(delivery -> {
            assertThat(delivery.channelType()).isEqualTo("phone"); // "whatsapp" from app code is the Phone type now
            // Failed when no Phone channel is set up yet; skipped when another test set one up (no number here).
            assertThat(delivery.status()).isIn(NotificationStatus.FAILED, NotificationStatus.SKIPPED);
            assertThat(delivery.error()).isNotBlank();
        });
        assertThat(MAIL).singleElement().satisfies(mail -> {
            assertThat(mail.getSubject()).isEqualTo("Welcome ann@example.org");
            assertThat(mail.getAllRecipients()[0].toString()).isEqualTo("ann@example.org");
            assertThat(mail.getFrom()[0].toString()).contains("desk@example.org");
        });

        // The channel's own test sends one message to the given address.
        as(post("/api/notifications/channels/Mail-" + suffix + "/test").contentType(MediaType.APPLICATION_JSON)
                .content("{\"to\": \"ops@example.org\"}"), ADMIN)
                .andExpect(status().isOk()).andExpect(jsonPath("$.sent").value(true));
        assertThat(MAIL).hasSize(2);
    }

    @Test
    void aPacedChannelsBacklogDrainsByItselfAndNeverHoldsTheInbox() throws Exception {
        String suffix = suffix();
        String url = "http://127.0.0.1:" + hookServer.getAddress().getPort() + "/hook";
        NotificationChannel paced = channel("Paced-" + suffix, "webhook", "http", "{\"url\": \"" + url + "\"}", "paced-secret");
        paced.setIsDefault(false);
        paced.getData().put("sends_per_second", 20);
        system(() -> channelRecords.insert(BaobabConstants.Resources.NOTIFICATION_CHANNEL, paced));
        int before = dispatcher.laneCapacity;
        dispatcher.laneCapacity = 2;   // a lane far smaller than its backlog, as 3,000 SMS against 1,000 places
        try {
            for (int i = 0; i < 12; i++) {
                int n = i;
                system(() -> notifications.notify("order.paid").via("Paced-" + suffix).subject("Paid " + n).send());
            }
            // The inbox is sent at once, though the paced lane is full and its rest waits saved.
            String subject = "Inbox " + suffix;
            system(() -> notifications.notify("order.paid").to(Recipient.user(ADMIN)).channels("system").subject(subject).send());
            long deadline = System.currentTimeMillis() + 5_000;
            while (jdbc.queryForObject("SELECT COUNT(*) FROM " + db.table("UserNotification") + " WHERE title = ?", Long.class, subject) < 1
                    && System.currentTimeMillis() < deadline) Thread.sleep(50);
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM " + db.table("UserNotification") + " WHERE title = ?", Long.class, subject)).isEqualTo(1);
            // No sweep runs here (an hour apart): the lane reads its next deliveries each time it empties.
            deadline = System.currentTimeMillis() + 15_000;
            while (HOOKS.size() < 12 && System.currentTimeMillis() < deadline) Thread.sleep(100);
            assertThat(HOOKS).hasSize(12);
        } finally {
            dispatcher.laneCapacity = before;
        }
    }

    @Test
    void aWebhookIsSignedAndRetriedUntilItGivesUp() throws Exception {
        String suffix = suffix();
        String url = "http://127.0.0.1:" + hookServer.getAddress().getPort() + "/hook";
        system(() -> channelRecords.insert(BaobabConstants.Resources.NOTIFICATION_CHANNEL,
                channel("Hook-" + suffix, "webhook", "http", "{\"url\": \"" + url + "\"}", "hook-secret")));

        NotificationOutcome sent = system(() -> notifications.notify("order.paid").via("Hook-" + suffix)
                .subject("Paid").data("order", "SO-1").sendNow());
        assertThat(sent.status()).isEqualTo(NotificationStatus.SENT);
        assertThat(HOOKS).singleElement().satisfies(hook -> {
            assertThat(hook.get("event")).isEqualTo("order.paid");
            assertThat(hook.get("body")).contains("\"order\":\"SO-1\"");
            try {
                assertThat(hook.get("signature")).isEqualTo("sha256=" + WebhookNotificationChannel.sign("hook-secret", hook.get("body")));
            } catch (Exception failed) {
                throw new AssertionError(failed);
            }
        });

        HOOK_STATUS.set(503);
        NotificationOutcome failing = system(() -> notifications.notify("order.paid").via("Hook-" + suffix).subject("Paid").sendNow());
        String delivery = failing.deliveries().get(0).name();
        assertThat(failing.deliveries().get(0).status()).isEqualTo(NotificationStatus.RETRYING);
        assertThat(failing.status()).isEqualTo(NotificationStatus.QUEUED);

        // Not due yet: nothing happens. Once due, the second and last attempt fails for good.
        system(() -> { dispatcher.dispatch(delivery); return null; });
        assertThat(HOOKS).hasSize(2);
        jdbc.update("UPDATE " + db.table("NotificationDelivery") + " SET next_attempt_at = ? WHERE name = ?",
                Timestamp.from(Instant.now().minusSeconds(5)), delivery);
        reset();
        HOOK_STATUS.set(503);
        system(() -> { dispatcher.dispatch(delivery); return null; });
        assertThat(HOOKS).hasSize(1);
        assertThat(system(() -> notifications.outcome(failing.notification())).status()).isEqualTo(NotificationStatus.FAILED);

        // A retry from Desk sends it again, and the notification follows.
        HOOK_STATUS.set(200);
        as(post("/api/notifications/deliveries/" + delivery + "/retry"), ADMIN).andExpect(status().isOk());
        String status = null;
        for (int i = 0; i < 50 && !NotificationStatus.SENT.equals(status); i++) {
            Thread.sleep(100);
            status = jdbc.queryForObject("SELECT status FROM " + db.table("NotificationDelivery") + " WHERE name = ?", String.class, delivery);
        }
        assertThat(status).isEqualTo(NotificationStatus.SENT);
        system(() -> {
            cache.workspace(BaobabConstants.CacheRegions.DOCUMENTS).clear();
            return null;
        });
        assertThat(system(() -> notifications.outcome(failing.notification())).status()).isEqualTo(NotificationStatus.SENT);
    }

    @Test
    void aResultIsOnlySavedByWhoeverStillHoldsTheDelivery() throws Exception {
        String channel = slowChannel();
        // Another server takes the delivery over while this one is still sending.
        SLOW.set(() -> jdbc.update("UPDATE " + db.table("NotificationDelivery") + " SET attempts = attempts + 1, lease_until = ? WHERE channel = ?",
                Timestamp.from(Instant.now().plusSeconds(600)), channel));
        NotificationOutcome outcome = system(() -> notifications.notify("slow.send").via(channel).subject("Slow").sendNow());
        Map<String, Object> row = jdbc.queryForMap("SELECT status, attempts, sent_at FROM " + db.table("NotificationDelivery") + " WHERE name = ?",
                outcome.deliveries().get(0).name());
        assertThat(row.get("status")).isEqualTo(NotificationStatus.SENDING);
        assertThat(row.get("attempts")).isEqualTo(2);
        assertThat(row.get("sent_at")).isNull();
    }

    @Test
    void aSlowSendKeepsItsLeaseSoNoOneSendsItAgain() throws Exception {
        String channel = slowChannel();
        Duration usual = dispatcher.leaseLength;
        dispatcher.leaseLength = Duration.ofMillis(600);
        AtomicInteger rivals = new AtomicInteger();
        SLOW.set(() -> {
            // Three lease lengths: another server's sweeper keeps finding the delivery.
            for (int i = 0; i < 9; i++) {
                try {
                    Thread.sleep(200);
                } catch (InterruptedException stopped) {
                    return;
                }
                if (jdbc.queryForObject("SELECT COUNT(*) FROM " + db.table("NotificationDelivery") + " WHERE channel = ? AND lease_until < ?", Integer.class,
                        channel, Timestamp.from(Instant.now())) > 0) rivals.incrementAndGet();
            }
        });
        try {
            NotificationOutcome outcome = system(() -> notifications.notify("slow.send").via(channel).subject("Slow").sendNow());
            assertThat(outcome.status()).isEqualTo(NotificationStatus.SENT);
            assertThat(rivals).hasValue(0);
            assertThat(HOOKS).hasSize(1);
            assertThat(jdbc.queryForMap("SELECT lease_until FROM " + db.table("NotificationDelivery") + " WHERE name = ?",
                    outcome.deliveries().get(0).name()).values()).containsOnlyNulls();
        } finally {
            dispatcher.leaseLength = usual;
        }
    }

    private String slowChannel() {
        String name = "Slow-" + suffix();
        String url = "http://127.0.0.1:" + hookServer.getAddress().getPort() + "/slow";
        system(() -> channelRecords.insert(BaobabConstants.Resources.NOTIFICATION_CHANNEL, channel(name, "webhook", "http", "{\"url\": \"" + url + "\"}", "s")));
        return name;
    }

    @Test
    void anHttpGatewaySendsEmailAndSmsFromSettings() throws Exception {
        String suffix = suffix();
        String base = "http://127.0.0.1:" + hookServer.getAddress().getPort() + "/gateway";
        // Email shaped like Mailtrap's send API: bearer token, JSON body, provider id from the answer.
        system(() -> channelRecords.insert(BaobabConstants.Resources.NOTIFICATION_CHANNEL, channel("Mail API " + suffix, "email", "http", """
                {"url": "%s/send", "from": "noreply@example.org", "from_name": "Ops", "message_id": "message_ids.0",
                 "body": {"from": {"email": "{{ from }}", "name": "{{ from_name }}"}, "to": [{"email": "{{ to }}"}],
                          "subject": "{{ subject }}", "text": "{{ text }}", "html": "{{ html }}", "category": "{{ event }}"}}
                """.formatted(base), "api-token")));
        NotificationOutcome mail = system(() -> notifications.notify("invoice.due").via("Mail API " + suffix)
                .to(Recipient.email("pat@example.org")).subject("Invoice due").body("<p>Pay <b>soon</b></p>").sendNow());
        assertThat(mail.status()).isEqualTo(NotificationStatus.SENT);
        assertThat(jdbc.queryForObject("SELECT provider_message_id FROM " + db.table("NotificationDelivery") + " WHERE name = ?", String.class,
                mail.deliveries().get(0).name())).isEqualTo("msg-42");
        assertThat(HOOKS).singleElement().satisfies(hook -> {
            assertThat(hook.get("path")).isEqualTo("/gateway/send");
            assertThat(hook.get("auth")).isEqualTo("Bearer api-token");
            Map<?, ?> sent = JsonMapper.builderWithJackson2Defaults().build().readValue(hook.get("body"), Map.class);
            assertThat(sent.get("from")).isEqualTo(Map.of("email", "noreply@example.org", "name", "Ops"));
            assertThat(sent.get("to")).isEqualTo(List.of(Map.of("email", "pat@example.org")));
            assertThat(sent.get("subject")).isEqualTo("Invoice due");
            // Email goes out inside the workspace's email layout.
            assertThat(String.valueOf(sent.get("html"))).startsWith("<!DOCTYPE html>").contains("<p>Pay <b>soon</b></p>");
            assertThat(sent.get("text")).isEqualTo("Pay soon");
            assertThat(sent.get("category")).isEqualTo("invoice.due");
        });

        // SMS as a form post with basic auth, the number in the path, and an empty placeholder left out.
        reset();
        system(() -> channelRecords.insert(BaobabConstants.Resources.NOTIFICATION_CHANNEL, channel("Texts " + suffix, "sms", "http", """
                {"url": "%s/sms/{{ to }}", "format": "form", "auth": "basic", "username": "AC1",
                 "body": {"To": "{{ to }}", "Body": "{{ text }}", "Link": "{{ link }}"}}
                """.formatted(base), "sms-secret")));
        NotificationOutcome sms = system(() -> notifications.notify("code.sent").via("Texts " + suffix)
                .to(Recipient.phone("+263 77 123")).text("Your code is 4821").sendNow());
        assertThat(sms.status()).isEqualTo(NotificationStatus.SENT);
        assertThat(HOOKS).singleElement().satisfies(hook -> {
            assertThat(hook.get("path")).isEqualTo("/gateway/sms/%2B263+77+123");
            assertThat(hook.get("type")).isEqualTo("application/x-www-form-urlencoded");
            assertThat(hook.get("auth")).isEqualTo("Basic " + Base64.getEncoder().encodeToString("AC1:sms-secret".getBytes()));
            assertThat(hook.get("body")).isEqualTo("To=%2B263+77+123&Body=Your+code+is+4821");
        });

        // A refused message fails for good; the provider's answer is kept.
        reset();
        HOOK_STATUS.set(400);
        NotificationOutcome refused = system(() -> notifications.notify("code.sent").via("Texts " + suffix)
                .to(Recipient.phone("+26377")).text("Hi").sendNow());
        assertThat(refused.deliveries().get(0).status()).isEqualTo(NotificationStatus.FAILED);
        assertThat(refused.deliveries().get(0).error()).contains("400");
    }

    @Test
    void peopleMuteEventsAndChannelsButNotMandatoryNotifications() throws Exception {
        String event = "report.ready." + suffix();
        as(put("/api/notifications/preferences").contentType(MediaType.APPLICATION_JSON)
                .content("{\"muted\": [{\"event\": \"%s\", \"channel_type\": \"system\"}]}".formatted(event)), DEVELOPER)
                .andExpect(status().isBadRequest());
        as(put("/api/notifications/preferences").contentType(MediaType.APPLICATION_JSON)
                .content("{\"muted\": [{\"event\": \"\", \"channel_type\": \"pigeon\"}]}"), DEVELOPER)
                .andExpect(status().isBadRequest());
        as(put("/api/notifications/preferences").contentType(MediaType.APPLICATION_JSON)
                .content("{\"muted\": [{\"channel_type\": \"system\"}]}"), DEVELOPER)
                .andExpect(status().isOk()).andExpect(jsonPath("$.muted[0].channel_type").value("system"))
                .andExpect(jsonPath("$.muted[0].event").value(""))
                .andExpect(jsonPath("$.channel_types").isArray());
        as(get("/api/notifications/preferences"), ADMIN).andExpect(jsonPath("$.muted").isEmpty());

        NotificationOutcome quiet = system(() -> notifications.notify(event).to(Recipient.user(DEVELOPER))
                .to(Recipient.user(ADMIN)).subject("Report ready").sendNow());
        assertThat(quiet.deliveries()).extracting(NotificationOutcome.Delivery::recipient, NotificationOutcome.Delivery::status)
                .containsExactlyInAnyOrder(org.assertj.core.groups.Tuple.tuple(DEVELOPER, NotificationStatus.SKIPPED),
                        org.assertj.core.groups.Tuple.tuple(ADMIN, NotificationStatus.SENT));

        NotificationOutcome urgent = system(() -> notifications.notify(event).to(Recipient.user(DEVELOPER))
                .subject("Password changed").mandatory().sendNow());
        assertThat(urgent.status()).isEqualTo(NotificationStatus.SENT);

        NotificationOutcome muted = system(() -> notifications.notify(event).to(Recipient.user(DEVELOPER)).subject("Again").sendNow());
        assertThat(muted.status()).isEqualTo(NotificationStatus.SUPPRESSED);
        assertThat(muted.deliveries().get(0).error()).isEqualTo("Muted by the recipient.");

        as(put("/api/notifications/preferences").contentType(MediaType.APPLICATION_JSON).content("{\"muted\": []}"), DEVELOPER)
                .andExpect(jsonPath("$.muted").isEmpty());
        // Through the document API, people see only their own preferences.
        as(put("/api/notifications/preferences").contentType(MediaType.APPLICATION_JSON)
                .content("{\"muted\": [{\"channel_type\": \"email\"}]}"), DEVELOPER).andExpect(status().isOk());
        as(get("/api/document/NotificationPreference"), ADMIN).andExpect(jsonPath("$[?(@.owner == '%s')]".formatted(DEVELOPER)).isEmpty());
    }

    @Test
    void anEmailCarriesTheRecordsPrintoutOnlyForPeopleWhoMayReadIt() throws Exception {
        String suffix = suffix();
        system(() -> channelRecords.insert(BaobabConstants.Resources.NOTIFICATION_CHANNEL, channel("Print-" + suffix, "email", "smtp",
                "{\"host\": \"mail.example.org\", \"from\": \"desk@example.org\"}", null)));
        String role = createRole("Printed " + suffix);
        MAIL.clear();

        system(() -> notifications.notification().channels("email").document("Role", role).attachPrintout()
                .to(Recipient.user(ADMIN), Recipient.email("outside-" + suffix + "@example.org"))
                .subject("Role sheet").body("<p>Attached</p>").sendNow());

        assertThat(MAIL).hasSize(2);
        for (MimeMessage mail : MAIL) {
            ByteArrayOutputStream raw = new ByteArrayOutputStream();
            mail.writeTo(raw);
            String text = raw.toString(StandardCharsets.UTF_8);
            if (mail.getAllRecipients()[0].toString().equals(ADMIN)) {
                assertThat(text).contains("application/pdf", "Role-");
            } else {
                // Sent by the system, so nobody vouched for an outside address: the message goes without the file.
                assertThat(text).doesNotContain("application/pdf");
            }
        }

        // Printed as the workspace: one complete PDF goes to everyone, the outside address included.
        MAIL.clear();
        system(() -> notifications.notification().channels("email").document("Role", role).attachPrintout().printoutAsWorkspace()
                .to(Recipient.user(ADMIN), Recipient.email("customer-" + suffix + "@example.org"))
                .subject("Role sheet").body("<p>Attached</p>").sendNow());
        assertThat(MAIL).hasSize(2);
        for (MimeMessage mail : MAIL) {
            ByteArrayOutputStream raw = new ByteArrayOutputStream();
            mail.writeTo(raw);
            assertThat(raw.toString(StandardCharsets.UTF_8)).contains("application/pdf");
        }
        // A caller can't ask for it through the data a request carries.
        MAIL.clear();
        system(() -> notifications.notification().channels("email").document("Role", role).attachPrintout()
                .data(ChannelAttachment.PRINTOUT_AS, ChannelAttachment.WORKSPACE)
                .to(Recipient.email("sneaky-" + suffix + "@example.org")).subject("Role sheet").body("<p>x</p>").sendNow());
        ByteArrayOutputStream sneaky = new ByteArrayOutputStream();
        MAIL.get(0).writeTo(sneaky);
        assertThat(sneaky.toString(StandardCharsets.UTF_8)).doesNotContain("application/pdf").contains("could not be attached");

        // The Print dialog's Send checks who it goes to.
        as(post("/api/print/Role/" + role + "/send").contentType(MediaType.APPLICATION_JSON).content("{\"to\": []}"), ADMIN)
                .andExpect(status().isBadRequest());
        as(post("/api/print/Role/" + role + "/send").contentType(MediaType.APPLICATION_JSON).content("{\"to\": [\"not an address\"]}"), ADMIN)
                .andExpect(status().isBadRequest());
        as(post("/api/print/Role/" + role + "/send").contentType(MediaType.APPLICATION_JSON)
                .content("{\"to\": [\"" + ADMIN + "\"], \"message\": \"For your file\"}"), ADMIN)
                .andExpect(status().isOk()).andExpect(jsonPath("$.notification").isNotEmpty());
    }

    @Test
    void aChannelNeedsAKnownTypeAndJsonSettings() {
        assertThatThrownBy(() -> system(() -> channelRecords.insert(BaobabConstants.Resources.NOTIFICATION_CHANNEL,
                channel("Bad " + suffix(), "pigeon", "coop", "{}", null)))).isInstanceOf(RuntimeException.class);
        assertThatThrownBy(() -> system(() -> channelRecords.insert(BaobabConstants.Resources.NOTIFICATION_CHANNEL,
                channel("Bad " + suffix(), "email", "smtp", "not json", null)))).isInstanceOf(RuntimeException.class);
    }

    private static NotificationChannel channel(String name, String type, String provider, String settings, String secret) {
        NotificationChannel channel = new NotificationChannel();
        channel.setResourceType(BaobabConstants.Resources.NOTIFICATION_CHANNEL);
        channel.setChannelName(name);
        channel.setChannelType(type);
        channel.setProvider(provider);
        channel.setEnabled(true);
        channel.setIsDefault(true);
        channel.setSettings(settings);
        channel.setSecret(secret);
        return channel;
    }

    private static <T> T system(Supplier<T> work) {
        return TenantContext.callAs(TenantContext.system(TENANT), work);
    }

    private static String suffix() {
        return UUID.randomUUID().toString().substring(0, 8);
    }

    private String createRole(String roleName) throws Exception {
        return JsonPath.read(as(post("/api/document/Role").contentType(MediaType.APPLICATION_JSON)
                .content("{\"role_name\": \"" + roleName + "\"}"), ADMIN)
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString(), "$.id");
    }

    private void grant(String roleId, String fragment) throws Exception {
        as(post("/api/document/RolePermission").contentType(MediaType.APPLICATION_JSON)
                .content("{\"role\": \"" + roleId + "\", \"has_access\": true, \"document_type\": \"Notification\", " + fragment + "}"), ADMIN)
                .andExpect(status().isCreated());
    }

    private String createUser(String name, String roleId) throws Exception {
        String email = name + "@example.org";
        as(post("/api/document/User").contentType(MediaType.APPLICATION_JSON).content("""
                {"email": "%s", "first_name": "%s", "last_name": "Tester", "primary_role": "%s"}
                """.formatted(email, name, roleId)), ADMIN).andExpect(status().isCreated());
        return email;
    }

    private ResultActions as(MockHttpServletRequestBuilder request, String actor) throws Exception {
        return mvc.perform(request.header("X-Baobab-Tenant", TENANT).header("X-Baobab-Actor", actor));
    }

    @Test
    void aStoredSecretIsNeverSentToANewDestination() {
        String name = "Mail-" + suffix();
        system(() -> channelRecords.insert(BaobabConstants.Resources.NOTIFICATION_CHANNEL,
                channel(name, "email", "smtp", "{\"host\": \"smtp.example.org\", \"from\": \"a@example.org\"}", "mail-secret")));
        NotificationChannel stored = system(() -> channelRecords.getDocument(BaobabConstants.Resources.NOTIFICATION_CHANNEL, name).orElseThrow());
        stored.setSettings("{\"host\": \"127.0.0.1\", \"from\": \"a@example.org\"}");
        assertThatThrownBy(() -> system(() -> channelRecords.save(stored))).hasMessageContaining("Enter the password or key again");
        NotificationChannel again = system(() -> channelRecords.getDocument(BaobabConstants.Resources.NOTIFICATION_CHANNEL, name).orElseThrow());
        again.setSettings("{\"host\": \"smtp2.example.org\", \"from\": \"a@example.org\"}");
        again.setSecret("new-secret");
        system(() -> channelRecords.save(again));
        NotificationChannel renamed = system(() -> channelRecords.getDocument(BaobabConstants.Resources.NOTIFICATION_CHANNEL, name).orElseThrow());
        renamed.setSettings("{\"host\": \"smtp2.example.org\", \"from\": \"b@example.org\"}");
        system(() -> channelRecords.save(renamed));
    }
}
