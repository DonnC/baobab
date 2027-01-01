package com.baobab.server.auth;

import com.baobab.core.Baobab;
import com.baobab.core.exception.BaobabValidationException;
import com.baobab.core.security.TenantContext;
import com.baobab.server.BaobabServerApplication;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;

import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** A forgotten password is reset with a one-time link sent by email, for accounts with a Baobab password only. */
@SpringBootTest(classes = BaobabServerApplication.class, properties = "baobab.security.authentication.local.enabled=true")
@ActiveProfiles("test")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class PasswordResetIntegrationTest {
    private static final String TENANT = "default";
    private static final Pattern TOKEN = Pattern.compile("token=([A-Za-z0-9_-]{20,})");

    @Autowired private PasswordResets resets;
    @Autowired private LocalBaobabCredentials credentials;
    @Autowired private JdbcTemplate jdbc;

    @Test
    void aResetLinkWorksOnceAndOnlyForAKnownLocalAccount() throws Exception {
        String email = "reset." + Long.toString(System.nanoTime(), 36) + "@example.org";
        TenantContext.runAs(TenantContext.system(TENANT), () -> Baobab.create("User",
                Map.of("email", email, "first_name", "Rudo", "last_name", "Reset")));
        credentials.setPassword(TENANT, email, "Old-password-123!");

        resets.start(TENANT, "nobody-" + email, "http://localhost:8080");
        resets.start(TENANT, email, "http://evil.example:8080");   // not this machine, and no public address set
        assertThat(links(email)).isEmpty();

        resets.start(TENANT, email, "http://localhost:8080");
        List<String> sent = links(email);
        assertThat(sent).hasSize(1);
        Matcher token = TOKEN.matcher(sent.get(0));
        assertThat(token.find()).isTrue();
        assertThat(sent.get(0)).contains("http://localhost:8080/desk-ui/reset-password?workspace=default&token=");

        // Asking again ends the earlier link; the newest one still works after the earlier one is tried.
        resets.start(TENANT, email, "http://localhost:8080");
        Matcher newest = TOKEN.matcher(links(email).stream().filter(link -> !link.contains(token.group(1))).findFirst().orElseThrow());
        assertThat(newest.find()).isTrue();
        assertThatThrownBy(() -> resets.finish(TENANT, token.group(1), "New-password-456!"))
                .isInstanceOf(BaobabValidationException.class).hasMessageContaining("not valid any more");

        assertThatThrownBy(() -> resets.finish(TENANT, "wrong-token", "New-password-456!")).isInstanceOf(BaobabValidationException.class);
        resets.finish(TENANT, newest.group(1), "New-password-456!");
        assertThat(credentials.authenticate(TENANT, email, "New-password-456!")).isNotNull();
        assertThatThrownBy(() -> resets.finish(TENANT, newest.group(1), "Another-password-789!"))
                .isInstanceOf(BaobabValidationException.class).hasMessageContaining("not valid any more");
    }

    private List<String> links(String email) {
        return jdbc.queryForList("SELECT CAST(additional_data AS VARCHAR) FROM tabNotification WHERE event = 'baobab.user.password_reset'"
                + " AND CAST(additional_data AS VARCHAR) LIKE ?", String.class, "%" + email + "%");
    }
}
