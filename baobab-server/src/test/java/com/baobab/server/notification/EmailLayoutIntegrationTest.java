package com.baobab.server.notification;

import com.baobab.core.cache.BaobabCacheManager;
import com.baobab.core.document.NotificationChannel;
import com.baobab.core.notification.ChannelMessage;
import com.baobab.core.notification.NotificationStatus;
import com.baobab.core.notification.Recipient;
import com.baobab.core.notification.ResolvedRecipient;
import com.baobab.core.security.TenantContext;
import com.baobab.core.utils.BaobabConstants;
import com.baobab.server.BaobabServerApplication;
import com.jayway.jsonpath.JsonPath;
import jakarta.mail.Session;
import jakarta.mail.internet.MimeMessage;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Properties;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Emails are sent inside the workspace's layout: the built-in one by default, or the workspace's own. */
@SpringBootTest(classes = BaobabServerApplication.class, properties = {
        "baobab.branding.product-name=Harbour",
        "baobab.branding.brand-color=#123456",
        "baobab.notifications.site-url=https://desk.example.org/",
        "baobab.notifications.sweep-interval-ms=3600000"})
@AutoConfigureMockMvc
@Import(EmailLayoutIntegrationTest.Mail.class)
@ActiveProfiles("test")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class EmailLayoutIntegrationTest {

    private static final String TENANT = "tenant-alpha";
    private static final String ADMIN = "admin@baobab.local";
    private static final List<MimeMessage> MAIL = new CopyOnWriteArrayList<>();

    @Autowired private MockMvc mvc;
    @Autowired private EmailLayoutService layouts;
    @Autowired private NotificationService notifications;
    @Autowired private NotificationChannelService channelRecords;
    @Autowired private BaobabCacheManager cache;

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

    @BeforeEach
    void reset() {
        MAIL.clear();
        system(() -> {
            cache.region(BaobabConstants.CacheRegions.DOCUMENTS).clear();
            return null;
        });
    }

    @Test
    void theBuiltInLayoutCarriesTheBrandTheMessageAndAnAbsoluteLink() {
        String html = system(() -> layouts.wrap(message("<p>Invoice <b>INV-1</b> is overdue.</p>", "/desk/documents/Invoice/INV-1")));

        assertThat(html).startsWith("<!DOCTYPE html>")
                .contains("Harbour", "#123456", "<p>Invoice <b>INV-1</b> is overdue.</p>", "Invoice overdue")
                .contains("https://desk.example.org/desk/documents/Invoice/INV-1", "Open in Harbour")
                .contains("ann@example.org");
        // A subject is text: it is escaped, never run as markup.
        assertThat(system(() -> layouts.wrap(new ChannelMessage("d", "n", TENANT, "e", ResolvedRecipient.ofEmail("ann@example.org"),
                "ann@example.org", "<script>x</script>", "<p>Hi</p>", null, null, null, null, null, null))))
                .doesNotContain("<script>x</script>").contains("&lt;script&gt;");
    }

    @Test
    void aWorkspaceEditsTurnsOffAndPreviewsItsLayout() throws Exception {
        as(post("/api/document/EmailLayout").contentType(MediaType.APPLICATION_JSON).content("{\"enabled\": true}"));
        // A layout that does not place the message, or does not parse, is refused.
        as(put("/api/document/EmailLayout/EmailLayout").contentType(MediaType.APPLICATION_JSON)
                .content("{\"html\": \"<p>No message here</p>\"}"))
                .andExpect(status().is4xxClientError());
        as(put("/api/document/EmailLayout/EmailLayout").contentType(MediaType.APPLICATION_JSON)
                .content("{\"html\": \"<div>${content?no_esc}[#if]</div>\"}"))
                .andExpect(status().is4xxClientError());

        String preview = JsonPath.read(as(post("/api/notifications/email-layout/preview").contentType(MediaType.APPLICATION_JSON)
                .content("{\"html\": \"<main>${brand.name}|${content?no_esc}|${footer!}</main>\", \"footer\": \"Ledger Ltd\"}"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString(), "$.html");
        assertThat(preview).startsWith("<main>Harbour|<p>Hi Ann,</p>").endsWith("|Ledger Ltd</main>");
        String builtIn = JsonPath.read(as(get("/api/notifications/email-layout/default"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString(), "$.html");
        assertThat(builtIn).contains("${content?no_esc}");

        saveLayout("{\"html\": \"<main>${content?no_esc}</main>\", \"footer\": \"  Ledger Ltd  \"}");
        assertThat(system(() -> layouts.wrap(message("<p>Hi</p>", null)))).isEqualTo("<main><p>Hi</p></main>");

        saveLayout("{\"enabled\": false}");
        assertThat(system(() -> layouts.wrap(message("<p>Hi</p>", null)))).isEqualTo("<p>Hi</p>");

        saveLayout("{\"enabled\": true, \"html\": null}");
    }

    @Test
    void emailChannelsSendTheWrappedMessage() throws Exception {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        NotificationChannel channel = new NotificationChannel();
        channel.setResourceType(BaobabConstants.Resources.NOTIFICATION_CHANNEL);
        channel.setIsDefault(true);
        channel.setChannelName("Mail-" + suffix);
        channel.setChannelType("email");
        channel.setProvider("smtp");
        channel.setSettings("{\"host\": \"mail.example.org\", \"from\": \"desk@example.org\"}");
        channel.setEnabled(true);
        system(() -> channelRecords.insert(BaobabConstants.Resources.NOTIFICATION_CHANNEL, channel));

        var outcome = system(() -> notifications.notification().channels("email")
                .to(Recipient.email("ann@example.org")).subject("Welcome").body("<p>Hello there</p>").sendNow());

        assertThat(outcome.status()).isEqualTo(NotificationStatus.SENT);
        ByteArrayOutputStream raw = new ByteArrayOutputStream();
        MAIL.get(0).writeTo(raw);
        assertThat(raw.toString(StandardCharsets.UTF_8)).contains("Harbour", "Hello there");
    }

    private void saveLayout(String json) throws Exception {
        as(put("/api/document/EmailLayout/EmailLayout").contentType(MediaType.APPLICATION_JSON).content(json))
                .andExpect(status().is2xxSuccessful());
        reset();
    }

    private static ChannelMessage message(String body, String link) {
        return new ChannelMessage("d", "n", TENANT, "e", ResolvedRecipient.ofEmail("ann@example.org"), "ann@example.org",
                "Invoice overdue", body, null, link, null, null, null, null);
    }

    private static <T> T system(Supplier<T> work) {
        return TenantContext.callAs(TenantContext.system(TENANT), work);
    }

    private ResultActions as(MockHttpServletRequestBuilder request) throws Exception {
        return mvc.perform(request.header("X-Baobab-Tenant", TENANT).header("X-Baobab-Actor", ADMIN));
    }
}
