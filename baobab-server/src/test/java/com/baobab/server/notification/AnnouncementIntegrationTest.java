package com.baobab.server.notification;

import com.baobab.core.Baobab;
import com.baobab.core.persistence.BaobabDB;
import com.baobab.core.security.BaobabSignInEvent;
import com.baobab.core.security.TenantContext;
import com.baobab.core.notification.Recipient;
import com.baobab.core.utils.BaobabConstants;
import com.baobab.server.BaobabServerApplication;
import com.jayway.jsonpath.JsonPath;
import java.time.LocalDateTime;
import java.time.ZoneId;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** An Announcement goes out as a notification that also shows as a banner, until it ends or is withdrawn. */
@SpringBootTest(classes = BaobabServerApplication.class, properties = "baobab.notifications.sweep-interval-ms=3600000")
@AutoConfigureMockMvc
@ActiveProfiles("test")
class AnnouncementIntegrationTest {
    private static final String ADMIN = "admin@baobab.local";
    private static final String DEVELOPER = "developer@baobab.local";

    @Autowired MockMvc mvc;
    @Autowired NotificationDispatcher dispatcher;
    @Autowired NotificationRecipients recipients;
    @Autowired ReadNotificationCleanup cleanup;
    @Autowired JdbcTemplate jdbc;
    @Autowired ApplicationEventPublisher events;
    @Autowired BaobabDB db;

    @Test
    void aSentAnnouncementShowsAsABannerUntilItIsWithdrawn() throws Exception {
        String subject = "Systems upgrade " + UUID.randomUUID().toString().substring(0, 8);
        String created = as(post("/api/document/Announcement").contentType(MediaType.APPLICATION_JSON).content("""
                {"subject": "%s", "level": "Warning", "message": "<p>From <b>6 pm</b>.</p><script>x()</script>",
                 "recipients": ["%s"], "show_until": "%s"}""".formatted(subject, DEVELOPER, Instant.now().plus(1, ChronoUnit.DAYS))), ADMIN)
                .andExpect(status().is2xxSuccessful()).andReturn().getResponse().getContentAsString();
        String name = JsonPath.read(created, "$.name");

        String sent = as(post("/api/document/Announcement/" + name + "/method/send").contentType(MediaType.APPLICATION_JSON).content("{}"), ADMIN)
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(sent).contains("\"reached\":1");

        String banners = waitForBanner(subject);
        assertThat(JsonPath.<String>read(banners, "$.items[0].priority")).isEqualToIgnoringCase("HIGH");
        assertThat(JsonPath.<String>read(banners, "$.items[0].message")).contains("From 6 pm.").doesNotContain("x()");
        assertThat(JsonPath.<String>read(banners, "$.items[0].link")).isEqualTo("/desk/announcements");
        // It is a notification: the person's Announcements page and bell list it too.
        assertThat(as(get("/api/notifications/inbox?announcements=true"), DEVELOPER).andReturn().getResponse().getContentAsString()).contains(subject);
        // The admin was not chosen, so it does not show for them.
        assertThat(as(get("/api/notifications/banners"), ADMIN).andReturn().getResponse().getContentAsString()).doesNotContain(subject);

        // A sent announcement is a record of what people were told.
        as(put("/api/document/Announcement/" + name).contentType(MediaType.APPLICATION_JSON).content("{\"subject\": \"Changed\"}"), ADMIN)
                .andExpect(status().is4xxClientError());

        as(post("/api/document/Announcement/" + name + "/method/withdraw").contentType(MediaType.APPLICATION_JSON).content("{}"), ADMIN)
                .andExpect(status().isOk());
        assertThat(as(get("/api/notifications/banners"), DEVELOPER).andReturn().getResponse().getContentAsString()).doesNotContain(subject);
        assertThat(as(get("/api/notifications/inbox?announcements=true"), DEVELOPER).andReturn().getResponse().getContentAsString()).contains(subject);

        // Ended banners are removed by the nightly clean-up once they are old enough.
        assertThat(cleanup.purgeBannersEndedBefore(Instant.now().plus(1, ChronoUnit.HOURS))).isPositive();
        assertThat(as(get("/api/notifications/inbox?announcements=true"), DEVELOPER).andReturn().getResponse().getContentAsString()).doesNotContain(subject);
    }

    @Test
    void aPopUpThatNeedsAcknowledgementKeepsComingBackUntilConfirmed() throws Exception {
        String subject = "Leave policy " + UUID.randomUUID().toString().substring(0, 8);
        String created = as(post("/api/document/Announcement").contentType(MediaType.APPLICATION_JSON).content("""
                {"subject": "%s", "shown_as": "Pop-up", "needs_acknowledgement": true, "level": "Warning",
                 "message": "<p>Read the <b>new</b> policy.</p><script>x()</script>",
                 "action_label": "Read the policy", "action_link": "/desk/documents/Task",
                 "recipients": ["%s"], "show_until": "%s"}""".formatted(subject, DEVELOPER, Instant.now().plus(1, ChronoUnit.DAYS))), ADMIN)
                .andExpect(status().is2xxSuccessful()).andReturn().getResponse().getContentAsString();
        String name = JsonPath.read(created, "$.name");
        as(post("/api/document/Announcement/" + name + "/method/send").contentType(MediaType.APPLICATION_JSON).content("{}"), ADMIN)
                .andExpect(status().isOk());

        String dialogs = waitFor("/api/notifications/dialogs", subject);
        String copy = JsonPath.<List<String>>read(dialogs, "$.items[?(@.title == '" + subject + "')].name").get(0);
        String item = "$.items[?(@.name == '" + copy + "')]";
        assertThat(JsonPath.<List<Object>>read(dialogs, item + ".needs_acknowledgement")).containsExactly(true);
        assertThat(JsonPath.<List<Object>>read(dialogs, item + ".action_label")).containsExactly("Read the policy");
        assertThat(JsonPath.<List<Object>>read(dialogs, item + ".link")).containsExactly("/desk/documents/Task");
        assertThat(JsonPath.<List<String>>read(dialogs, item + ".body").get(0)).contains("<b>new</b>").doesNotContain("script");
        // A pop-up is not a banner.
        assertThat(as(get("/api/notifications/banners"), DEVELOPER).andReturn().getResponse().getContentAsString()).doesNotContain(subject);

        // Reading it in the bell is not confirming it.
        as(post("/api/notifications/inbox/" + copy + "/read"), DEVELOPER).andExpect(status().isOk());
        assertThat(dialogs()).contains(subject);
        // Remind me later puts it off.
        as(post("/api/notifications/inbox/" + copy + "/remind-later"), DEVELOPER).andExpect(status().isOk());
        assertThat(dialogs()).doesNotContain(subject);
        // ...until they next sign in.
        events.publishEvent(new BaobabSignInEvent(BaobabSignInEvent.Outcome.SUCCEEDED,
                "default", DEVELOPER, "127.0.0.1", "", BaobabSignInEvent.PASSWORD, "", Instant.now()));
        assertThat(dialogs()).contains(subject);
        // Someone else cannot answer it.
        as(post("/api/notifications/inbox/" + copy + "/acknowledge"), ADMIN).andExpect(status().isNotFound());

        as(post("/api/notifications/inbox/" + copy + "/acknowledge"), DEVELOPER)
                .andExpect(status().isOk()).andExpect(jsonPath("$.acknowledged_at").isNotEmpty());
        assertThat(dialogs()).doesNotContain(subject);
        as(get("/api/document/Announcement/" + name), ADMIN).andExpect(jsonPath("$.acknowledged").value(1));
        // The audit trail keeps the confirmation after the notice itself is purged; it is written in the background.
        String audit = "SELECT COUNT(*) FROM " + db.table(BaobabConstants.Resources.AUDIT_EVENT)
                + " WHERE action = ? AND label = ?";
        long recorded = 0;
        for (int attempt = 0; attempt < 50 && recorded == 0; attempt++) {
            recorded = jdbc.queryForObject(audit, Long.class, DialogAcknowledgements.ACTION, subject);
            if (recorded == 0) Thread.sleep(100);
        }
        assertThat(recorded).isEqualTo(1);
        // Confirming twice counts once.
        as(post("/api/notifications/inbox/" + copy + "/acknowledge"), DEVELOPER).andExpect(status().isOk());
        as(get("/api/document/Announcement/" + name), ADMIN).andExpect(jsonPath("$.acknowledged").value(1));
    }

    @Test
    void aPlainPopUpEndsWhenClosedAndAButtonMustStayInsideBaobab() throws Exception {
        String subject = "Canteen " + UUID.randomUUID().toString().substring(0, 8);
        String outside = JsonPath.read(as(post("/api/document/Announcement").contentType(MediaType.APPLICATION_JSON).content("""
                {"subject": "%s", "shown_as": "Pop-up", "action_label": "Go", "action_link": "https://example.com",
                 "recipients": ["%s"], "show_until": "%s"}""".formatted(subject, DEVELOPER, Instant.now().plus(1, ChronoUnit.DAYS))), ADMIN)
                .andReturn().getResponse().getContentAsString(), "$.name");
        as(post("/api/document/Announcement/" + outside + "/method/send").contentType(MediaType.APPLICATION_JSON).content("{}"), ADMIN)
                .andExpect(status().is4xxClientError());

        String name = JsonPath.read(as(post("/api/document/Announcement").contentType(MediaType.APPLICATION_JSON).content("""
                {"subject": "%s", "shown_as": "Pop-up", "recipients": ["%s"], "show_until": "%s"}""".formatted(subject, DEVELOPER,
                Instant.now().plus(1, ChronoUnit.DAYS))), ADMIN).andReturn().getResponse().getContentAsString(), "$.name");
        as(post("/api/document/Announcement/" + name + "/method/send").contentType(MediaType.APPLICATION_JSON).content("{}"), ADMIN)
                .andExpect(status().isOk());
        String dialogs = waitFor("/api/notifications/dialogs", subject);
        String copy = JsonPath.<List<String>>read(dialogs, "$.items[?(@.title == '" + subject + "')].name").get(0);
        // It needs no acknowledgement, so there is nothing to acknowledge; closing it ends it.
        as(post("/api/notifications/inbox/" + copy + "/acknowledge"), DEVELOPER).andExpect(status().is4xxClientError());
        as(post("/api/notifications/inbox/" + copy + "/read"), DEVELOPER).andExpect(status().isOk());
        assertThat(dialogs()).doesNotContain(subject);
    }

    @Test
    void everyoneReachesEveryEnabledUserWithoutListingThem() {
        long everyone = TenantContext.callAs(TenantContext.system("default"),
                () -> recipients.count(recipients.audienceOf(List.of(Recipient.everyone()), null)));
        long two = TenantContext.callAs(TenantContext.system("default"),
                () -> recipients.count(recipients.audienceOf(List.of(Recipient.user(ADMIN), Recipient.user(DEVELOPER)), null)));
        assertThat(everyone).isGreaterThanOrEqualTo(two).isGreaterThanOrEqualTo(2);
    }

    @Test
    void aNewAnnouncementIsForEveryoneForAWeekUnlessToldOtherwise() throws Exception {
        String created = as(post("/api/document/Announcement").contentType(MediaType.APPLICATION_JSON).content("""
                {"subject": "Defaults", "recipients": []}"""), ADMIN).andExpect(status().is2xxSuccessful()).andReturn().getResponse().getContentAsString();
        assertThat(JsonPath.<List<String>>read(created, "$.recipients")).containsExactly("everyone");
        Instant until = Instant.parse(JsonPath.read(created, "$.show_until"));
        assertThat(until).isBetween(Instant.now().plus(6, ChronoUnit.DAYS), Instant.now().plus(8, ChronoUnit.DAYS));
    }

    @Test
    void aDateAndTimeFromTheFormsPickerIsTheWorkspacesLocalTime() throws Exception {
        String created = as(post("/api/document/Announcement").contentType(MediaType.APPLICATION_JSON).content("""
                {"subject": "Picker", "recipients": ["everyone"], "show_until": "2027-01-01T17:42"}"""), ADMIN)
                .andExpect(status().is2xxSuccessful()).andReturn().getResponse().getContentAsString();
        ZoneId zone = TenantContext.callAs(TenantContext.system("default"), () -> Baobab.settings().regional().timeZone());
        assertThat(Instant.parse(JsonPath.read(created, "$.show_until")))
                .isEqualTo(LocalDateTime.of(2027, 1, 1, 17, 42).atZone(zone).toInstant());
    }

    private String dialogs() throws Exception {
        return as(get("/api/notifications/dialogs"), DEVELOPER).andReturn().getResponse().getContentAsString();
    }

    private String waitFor(String path, String subject) throws Exception {
        for (int attempt = 0; attempt < 50; attempt++) {
            TenantContext.runAs(TenantContext.system("default"), dispatcher::sweep);
            String page = as(get(path), DEVELOPER).andReturn().getResponse().getContentAsString();
            if (page.contains(subject)) return page;
            Thread.sleep(100);
        }
        throw new AssertionError(path + " never showed " + subject + " to " + DEVELOPER);
    }

    private String waitForBanner(String subject) throws Exception {
        for (int attempt = 0; attempt < 50; attempt++) {
            TenantContext.runAs(TenantContext.system("default"), dispatcher::sweep);
            String banners = as(get("/api/notifications/banners"), DEVELOPER).andReturn().getResponse().getContentAsString();
            if (banners.contains(subject)) return banners;
            Thread.sleep(100);
        }
        throw new AssertionError("The banner never reached " + DEVELOPER);
    }

    private ResultActions as(MockHttpServletRequestBuilder request, String actor) throws Exception {
        return mvc.perform(request.header("X-Baobab-Tenant", "default").header("X-Baobab-Actor", actor));
    }
}
