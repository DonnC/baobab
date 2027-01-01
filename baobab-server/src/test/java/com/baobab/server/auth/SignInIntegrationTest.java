package com.baobab.server.auth;

import com.baobab.core.security.BaobabAuthenticatedUser;
import com.baobab.core.security.BaobabAuthenticationProvider;
import com.baobab.core.security.BaobabSecurityService;
import com.baobab.core.security.BaobabTokenAuthenticator;
import com.baobab.server.BaobabServerApplication;
import com.jayway.jsonpath.JsonPath;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.util.Base64;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Sessions, tokens and machine clients, through the whole filter chain, with sessions in the database (Redis: RedisSessionsIntegrationTest). */
@SpringBootTest(classes = BaobabServerApplication.class, properties = {
        "baobab.redis.enabled=false", "baobab.security.development-actor-auth-enabled=false", "baobab.security.login-rate-limit.account-attempts=1000",
        "baobab.security.login-rate-limit.address-attempts=1000"})
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(SignInIntegrationTest.People.class)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class SignInIntegrationTest {

    private static final String ADMIN = BaobabSecurityService.ADMIN_EMAIL;
    private static final String DEVELOPER = BaobabSecurityService.DEVELOPER_EMAIL;

    @Autowired private MockMvc mvc;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private BaobabSignIn signIn;
    @Autowired private PasswordEncoder passwords;

    @TestConfiguration
    static class People {
        @Bean
        BaobabAuthenticationProvider signInTestPeople() {
            return request -> {
                if (!"right".equals(request.password())) throw new BadCredentialsException("Wrong");
                return user(request.username(), request.tenantId());
            };
        }

        @Bean
        BaobabTokenAuthenticator signInTestPartner() {
            return (token, tenant) -> token.equals("partner-token") ? Optional.of(user(ADMIN, tenant)) : Optional.empty();
        }

        private static BaobabAuthenticatedUser user(String name, String tenant) {
            // An app's provider may put its own types in the metadata.
            return new BaobabAuthenticatedUser(name, name, name, null, tenant, Set.of(),
                    Map.of("source", BaobabSecurityService.LOCAL_IDENTITY_SOURCE, "branch", new Branch("Harare")));
        }

        record Branch(String name) { }
    }

    @Test
    void theTokenWorksLikeTheCookieAndNeedsNoCsrfToken() throws Exception {
        MockHttpServletResponse login = signIn(ADMIN);
        String token = token(login);

        mvc.perform(get("/api/auth/me").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk()).andExpect(jsonPath("$.metadata.branch.name").value("Harare"));
        mvc.perform(post("/api/auth/logout").header("Authorization", "Bearer " + token)).andExpect(status().isNoContent());
        mvc.perform(get("/api/auth/me").header("Authorization", "Bearer " + token)).andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("BB-11"));
        mvc.perform(get("/api/auth/me").cookie(cookie(login))).andExpect(status().isUnauthorized());
    }

    @Test
    void signingInAgainChangesTheSessionsId() throws Exception {
        Cookie planted = cookie(signIn(DEVELOPER));
        MockHttpServletResponse login = mvc.perform(login(ADMIN, "right").cookie(planted)).andReturn().getResponse();

        assertThat(cookie(login).getValue()).isNotEqualTo(planted.getValue());
        mvc.perform(get("/api/auth/me").cookie(planted)).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/auth/me").cookie(cookie(login))).andExpect(jsonPath("$.username").value(ADMIN));
    }

    @Test
    void aSessionBelongsToItsWorkspace() throws Exception {
        MockHttpServletResponse login = signIn(ADMIN);

        mvc.perform(get("/api/auth/me").header("Authorization", "Bearer " + token(login)).header("X-Baobab-Tenant", "tenant-alpha"))
                .andExpect(status().isUnauthorized());
        mvc.perform(get("/api/auth/me").cookie(cookie(login)).header("X-Baobab-Tenant", "tenant-alpha"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void aSessionEndsAfterItsLongestLifetimeHoweverBusy() throws Exception {
        MockHttpServletResponse login = signIn(ADMIN);
        long thirteenHours = 13 * 3600 * 1000L;
        jdbc.update("UPDATE SPRING_SESSION SET CREATION_TIME = CREATION_TIME - ? WHERE SESSION_ID = ?", thirteenHours, token(login));

        mvc.perform(get("/api/auth/me").cookie(cookie(login))).andExpect(status().isUnauthorized());
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM SPRING_SESSION WHERE SESSION_ID = ?", Integer.class, token(login))).isZero();
    }

    @Test
    void aSessionThisVersionCannotReadIsSignedOut() throws Exception {
        MockHttpServletResponse login = signIn(ADMIN);
        jdbc.update("UPDATE SPRING_SESSION_ATTRIBUTES SET ATTRIBUTE_BYTES = ? WHERE SESSION_PRIMARY_ID = "
                + "(SELECT PRIMARY_ID FROM SPRING_SESSION WHERE SESSION_ID = ?)", new byte[]{1, 2, 3}, token(login));

        mvc.perform(get("/api/branding").cookie(cookie(login))).andExpect(status().isOk());
        mvc.perform(get("/api/document/User").cookie(cookie(login))).andExpect(status().isUnauthorized());
        mvc.perform(login(ADMIN, "right").cookie(cookie(login))).andExpect(status().isOk());
    }

    @Test
    void aUsersOtherSessionsCanBeEnded() throws Exception {
        MockHttpServletResponse kept = signIn(ADMIN);
        MockHttpServletResponse ended = signIn(ADMIN);
        MockHttpServletResponse other = signIn(DEVELOPER);

        signIn.endSessions("tenant-alpha", ADMIN, null);
        mvc.perform(get("/api/auth/me").cookie(cookie(ended))).andExpect(status().isOk());
        signIn.endSessions("default", ADMIN, token(kept));

        mvc.perform(get("/api/auth/me").cookie(cookie(kept))).andExpect(status().isOk());
        mvc.perform(get("/api/auth/me").cookie(cookie(ended))).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/auth/me").cookie(cookie(other))).andExpect(status().isOk());
    }

    @Test
    void machineClientsAndAppTokensStartNoSession() throws Exception {
        int before = jdbc.queryForObject("SELECT COUNT(*) FROM SPRING_SESSION", Integer.class);

        mvc.perform(get("/api/document/User").header("Authorization", "Bearer partner-token")).andExpect(status().isOk());
        mvc.perform(get("/api/document/User").header("Authorization", "Bearer unknown")).andExpect(status().isUnauthorized());
        mvc.perform(login(ADMIN, "wrong")).andExpect(status().isUnauthorized());

        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM SPRING_SESSION", Integer.class)).isEqualTo(before);
    }

    @Test
    void malformedOrPartialCredentialsAreRefusedEvenWithASession() throws Exception {
        Cookie session = cookie(signIn(ADMIN));
        for (String authorization : new String[]{"Basic !!!", "Bearer ", "Digest x", "Basic "
                + Base64.getEncoder().encodeToString("no-secret:".getBytes())}) {
            mvc.perform(get("/api/document/User").cookie(session).header("Authorization", authorization))
                    .andExpect(status().isUnauthorized());
        }
        mvc.perform(get("/api/document/User").cookie(session).header("X-Baobab-Client-Id", "only-id"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void anActorHeaderIsNoProofOfIdentity() throws Exception {
        mvc.perform(get("/api/document/User").header("X-Baobab-Actor", ADMIN)).andExpect(status().isUnauthorized());
    }

    @Test
    void signingInIgnoresStaleCredentials() throws Exception {
        mvc.perform(login("/business/api/auth/login", ADMIN, "right").contextPath("/business").header("Authorization", "Bearer expired")).andExpect(status().isOk());
    }

    @Test
    void newHashesNameTheirAlgorithmAndOldOnesStillMatch() {
        String old = new BCryptPasswordEncoder().encode("secret");

        assertThat(passwords.encode("secret")).startsWith("{bcrypt}");
        assertThat(passwords.matches("secret", old)).isTrue();
        assertThat(passwords.upgradeEncoding(old)).isTrue();
    }

    private MockHttpServletResponse signIn(String username) throws Exception {
        return mvc.perform(login(username, "right")).andExpect(status().isOk()).andReturn().getResponse();
    }

    private static MockHttpServletRequestBuilder login(String username, String password) {
        return login("/api/auth/login", username, password);
    }

    private static MockHttpServletRequestBuilder login(String path, String username, String password) {
        return post(path).contentType(MediaType.APPLICATION_JSON)
                .content("{\"username\":\"" + username + "\",\"password\":\"" + password + "\"}");
    }

    private static Cookie cookie(MockHttpServletResponse login) {
        return login.getCookie(BaobabSessionIdResolver.COOKIE);
    }

    private static String token(MockHttpServletResponse login) throws Exception {
        return JsonPath.read(login.getContentAsString(), "$.accessToken");
    }
}
