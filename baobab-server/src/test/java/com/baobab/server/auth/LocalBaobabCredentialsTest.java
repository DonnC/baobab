package com.baobab.server.auth;

import com.baobab.core.security.*;
import tools.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import java.nio.file.*;
import java.util.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class LocalBaobabCredentialsTest {
    @TempDir Path directory;
    final JdbcTemplate jdbc = new JdbcTemplate(new DriverManagerDataSource(
            "jdbc:h2:mem:local_" + UUID.randomUUID() + ";MODE=PostgreSQL;DB_CLOSE_DELAY=-1", "sa", ""));
    final BCryptPasswordEncoder encoder = new BCryptPasswordEncoder();
    final BaobabSecurityService security = mock(BaobabSecurityService.class);
    final ObjectMapper mapper = tools.jackson.databind.json.JsonMapper.builderWithJackson2Defaults().build();
    LocalBaobabCredentials store() { return new LocalBaobabCredentials(jdbc, encoder, security, mapper); }
    Path bootstrap(String password) throws Exception {
        Path file = directory.resolve("bootstrap.json");
        Files.writeString(file, mapper.writeValueAsString(Map.of("admin", encoder.encode(password),
                "test", encoder.encode("test-password-123"))));
        return file;
    }
    void active(boolean enabled) {
        when(security.resolveSnapshot("default", BaobabSecurityService.ADMIN_EMAIL, false)).thenReturn(
                new BaobabSecuritySnapshot("default", false, new BaobabCurrentUser(
                        BaobabSecurityService.ADMIN_EMAIL, BaobabSecurityService.ADMIN_EMAIL, "Administrator",
                        enabled, enabled ? "Active" : "Disabled", List.of("System Manager"), "System Manager"), Map.of(), Map.of()));
    }
    @Test void bootstrapIsConsumedAndRestartNeverResetsCredentials() throws Exception {
        var first = store(); Path file = bootstrap("admin-password-123");
        first.bootstrap("default", file);
        assertThat(file).doesNotExist();
        store().bootstrap("default", bootstrap("replacement-password-123"));
        active(true);
        var user = first.authenticate("default", "ADMIN@BAOBAB.LOCAL", "admin-password-123");
        assertThat(user.metadata()).containsEntry("source", "local");
        assertThat(user.roles()).contains("System Manager");
        assertThat(mapper.writeValueAsString(user)).doesNotContain("password", "$2");
        assertThatThrownBy(() -> first.authenticate("default", BaobabSecurityService.ADMIN_EMAIL, "replacement-password-123"))
                .isInstanceOf(org.springframework.security.authentication.BadCredentialsException.class);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM baobab_auth_credentials", Integer.class)).isEqualTo(2);
    }
    @Test void theDemoDeveloperGetsAPasswordOnceAndKeepsAChosenOne() {
        var store = store();
        store.provisionDemoDeveloper("default");
        String sql = "SELECT password_hash FROM baobab_auth_credentials WHERE user_name = ?";
        assertThat(encoder.matches("developer-secret", jdbc.queryForObject(sql, String.class, BaobabSecurityService.DEVELOPER_EMAIL))).isTrue();
        store.changePassword("default", BaobabSecurityService.DEVELOPER_EMAIL, "developer-secret", "my-own-password-1");
        store.provisionDemoDeveloper("default");
        assertThat(encoder.matches("my-own-password-1", jdbc.queryForObject(sql, String.class, BaobabSecurityService.DEVELOPER_EMAIL))).isTrue();
    }
    @Test void passwordsAreTenantBoundAndDisabledUsersCannotLogin() throws Exception {
        var store = store(); store.bootstrap("default", bootstrap("admin-password-123")); active(true);
        assertThatThrownBy(() -> store.authenticate("another", BaobabSecurityService.ADMIN_EMAIL, "admin-password-123"))
                .isInstanceOf(org.springframework.security.authentication.BadCredentialsException.class);
        active(false);
        assertThatThrownBy(() -> store.authenticate("default", BaobabSecurityService.ADMIN_EMAIL, "admin-password-123"))
                .isInstanceOf(org.springframework.security.authentication.BadCredentialsException.class);
    }
    @Test void malformedBootstrapCannotPartiallyInitializeAccounts() throws Exception {
        var store = store(); Path file = directory.resolve("invalid.json");
        Files.writeString(file, mapper.writeValueAsString(Map.of("admin", encoder.encode("admin-password-123"), "test", "plaintext")));
        assertThatThrownBy(() -> store.bootstrap("default", file)).isInstanceOf(IllegalArgumentException.class);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM baobab_auth_credentials", Integer.class)).isZero();
        assertThat(file).exists();
    }
}
