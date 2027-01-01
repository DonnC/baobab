package com.baobab.server.api;

import com.baobab.core.notification.SystemEvents;
import com.baobab.core.security.BaobabSecurityService;
import com.baobab.server.BaobabServerApplication;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.ObjectMapper;
import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Local accounts: administrators set passwords, users change their own, and only the newest one signs in. */
@SpringBootTest(classes = BaobabServerApplication.class,
        properties = {"baobab.security.authentication.local.enabled=true",
                "baobab.security.authentication.local.initial-passwords-file=target/password-test/initial-passwords.txt"})
@AutoConfigureMockMvc
@ActiveProfiles("test")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class BaobabPasswordIntegrationTest {

    private static final String TENANT = "default";
    private static final String ADMIN = BaobabSecurityService.ADMIN_EMAIL;

    @Autowired private MockMvc mvc;
    @Autowired private ObjectMapper mapper;
    @Autowired private JdbcTemplate jdbc;

    private int passwordNotices(String ignoredEmail) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM tabNotification WHERE event = ? AND subject = 'Your password was changed'",
                Integer.class, SystemEvents.PASSWORD_CHANGED);
    }

    @Test
    void administratorsSetPasswordsAndUsersChangeTheirOwn() throws Exception {
        String email = "teller-" + UUID.randomUUID().toString().substring(0, 8) + "@example.org";
        mvc.perform(post("/api/document/User").header("X-Baobab-Tenant", TENANT).header("X-Baobab-Actor", ADMIN)
                .contentType(MediaType.APPLICATION_JSON).content("{\"email\": \"" + email + "\", \"first_name\": \"Teller\"}"))
                .andExpect(status().isCreated());

        setPassword(email, "copper-river-ledger-42", null, null).andExpect(status().isForbidden());
        setPassword(email, "short", ADMIN, null).andExpect(status().isBadRequest());
        setPassword(email, "copper-river-ledger-42", ADMIN, null).andExpect(status().isNoContent());

        String token = JsonPath.read(signIn(email, "copper-river-ledger-42").andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(), "$.accessToken");
        setPassword(ADMIN, "taking-over-the-admin-1", null, token).andExpect(status().isForbidden());

        changePassword(token, "not-my-password-at-all", "granite-harbour-77-lamp").andExpect(status().isForbidden());
        int noticed = passwordNotices(email);
        changePassword(token, "copper-river-ledger-42", "granite-harbour-77-lamp").andExpect(status().isNoContent());
        // The person is told, so a change they did not make does not go unnoticed.
        assertThat(passwordNotices(email)).isEqualTo(noticed + 1);

        signIn(email, "copper-river-ledger-42").andExpect(status().isUnauthorized());
        signIn(email, "granite-harbour-77-lamp").andExpect(status().isOk());
    }

    @Test
    void firstTimePasswordsMustBeChangedBeforeAnythingElse() throws Exception {
        Path file = Path.of("target/password-test/initial-passwords.txt");
        String line = Files.readAllLines(file).stream().filter(l -> l.startsWith(TENANT + " " + ADMIN + " ")).findFirst().orElseThrow();
        String initial = line.split(" ")[2];

        String limited = JsonPath.read(signIn(ADMIN, initial).andExpect(status().isOk())
                .andExpect(jsonPath("$.user.metadata.passwordChangeRequired").value(true))
                .andReturn().getResponse().getContentAsString(), "$.accessToken");
        mvc.perform(get("/api/document/User").header("X-Baobab-Tenant", TENANT).header("Authorization", "Bearer " + limited))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("BB-14"));
        mvc.perform(get("/api/auth/me").header("X-Baobab-Tenant", TENANT).header("Authorization", "Bearer " + limited))
                .andExpect(status().isOk());

        String full = JsonPath.read(changePassword(limited, initial, "basalt-meadow-91-quill").andExpect(status().isOk())
                .andExpect(jsonPath("$.user.metadata.passwordChangeRequired").doesNotExist())
                .andReturn().getResponse().getContentAsString(), "$.accessToken");
        mvc.perform(get("/api/auth/me").header("X-Baobab-Tenant", TENANT).header("Authorization", "Bearer " + limited))
                .andExpect(status().isUnauthorized());
        mvc.perform(get("/api/document/User").header("X-Baobab-Tenant", TENANT).header("Authorization", "Bearer " + full))
                .andExpect(status().isOk());
        assertThat(Files.exists(file) ? Files.readString(file) : "").doesNotContain(ADMIN);

        // A reset by an administrator can ask for a new password at the next sign-in.
        String email = "clerk-" + UUID.randomUUID().toString().substring(0, 8) + "@example.org";
        mvc.perform(post("/api/document/User").header("X-Baobab-Tenant", TENANT).header("X-Baobab-Actor", ADMIN)
                .contentType(MediaType.APPLICATION_JSON).content("{\"email\": \"" + email + "\", \"first_name\": \"Clerk\"}"))
                .andExpect(status().isCreated());
        mvc.perform(put("/api/auth/users/" + email + "/password").header("X-Baobab-Tenant", TENANT).header("X-Baobab-Actor", ADMIN)
                .contentType(MediaType.APPLICATION_JSON)
                .content(mapper.writeValueAsString(Map.of("password", "willow-signal-38-ember", "require_change", true))))
                .andExpect(status().isNoContent());
        signIn(email, "willow-signal-38-ember").andExpect(status().isOk())
                .andExpect(jsonPath("$.user.metadata.passwordChangeRequired").value(true));
    }

    private ResultActions setPassword(String user, String password, String actor, String token) throws Exception {
        var request = put("/api/auth/users/" + user + "/password").header("X-Baobab-Tenant", TENANT)
                .contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(Map.of("password", password)));
        if (actor != null) request.header("X-Baobab-Actor", actor);
        if (token != null) request.header("Authorization", "Bearer " + token);
        return mvc.perform(request);
    }

    private ResultActions changePassword(String token, String current, String next) throws Exception {
        return mvc.perform(post("/api/auth/password").header("X-Baobab-Tenant", TENANT)
                .header("Authorization", "Bearer " + token).contentType(MediaType.APPLICATION_JSON)
                .content(mapper.writeValueAsString(Map.of("current_password", current, "new_password", next))));
    }

    private ResultActions signIn(String email, String password) throws Exception {
        return mvc.perform(post("/api/auth/login").header("X-Baobab-Tenant", TENANT).contentType(MediaType.APPLICATION_JSON)
                .content(mapper.writeValueAsString(Map.of("username", email, "password", password))));
    }
}
