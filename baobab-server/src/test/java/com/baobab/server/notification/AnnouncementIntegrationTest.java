package com.baobab.server.notification;

import com.baobab.core.security.TenantContext;
import com.baobab.core.notification.Recipient;
import com.baobab.server.BaobabServerApplication;
import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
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
    void everyoneReachesEveryEnabledUserWithoutListingThem() {
        long everyone = TenantContext.callAs(TenantContext.system("default"),
                () -> recipients.count(recipients.audienceOf(List.of(Recipient.everyone()), null)));
        long two = TenantContext.callAs(TenantContext.system("default"),
                () -> recipients.count(recipients.audienceOf(List.of(Recipient.user(ADMIN), Recipient.user(DEVELOPER)), null)));
        assertThat(everyone).isGreaterThanOrEqualTo(two).isGreaterThanOrEqualTo(2);
    }

    @Test
    void aDraftNeedsSomeoneToSendTo() throws Exception {
        as(post("/api/document/Announcement").contentType(MediaType.APPLICATION_JSON).content("""
                {"subject": "Nobody", "recipients": [], "show_until": "%s"}""".formatted(Instant.now().plus(1, ChronoUnit.DAYS))), ADMIN)
                .andExpect(status().is4xxClientError());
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
