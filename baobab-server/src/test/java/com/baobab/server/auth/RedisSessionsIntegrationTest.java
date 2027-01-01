package com.baobab.server.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.baobab.core.security.BaobabSecurityService;
import com.baobab.server.BaobabServerApplication;
import com.jayway.jsonpath.JsonPath;
import jakarta.servlet.http.Cookie;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.data.redis.connection.RedisConnection;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.session.SessionRepository;
import org.springframework.session.data.redis.RedisIndexedSessionRepository;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/**
 * Sign-in sessions kept in Redis, through the whole filter chain. Needs a throwaway Redis:
 * {@code docker run -d --rm -p 56379:6379 redis:8.10.3} and {@code BAOBAB_REDIS_TEST_URL=redis://127.0.0.1:56379}.
 */
@EnabledIfEnvironmentVariable(named = "BAOBAB_REDIS_TEST_URL", matches = "redis.*")
@SpringBootTest(classes = BaobabServerApplication.class, properties = {
        "baobab.security.development-actor-auth-enabled=false", "baobab.security.login-rate-limit.account-attempts=1000",
        "baobab.security.login-rate-limit.address-attempts=1000"})
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(SignInIntegrationTest.People.class)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class RedisSessionsIntegrationTest {

    private static final String ADMIN = BaobabSecurityService.ADMIN_EMAIL;
    private static final String DEVELOPER = BaobabSecurityService.DEVELOPER_EMAIL;
    private static final String PREFIX = "test-" + UUID.randomUUID();

    @DynamicPropertySource
    static void redis(DynamicPropertyRegistry properties) {
        properties.add("baobab.redis.enabled", () -> "true");
        properties.add("baobab.redis.url", () -> System.getenv("BAOBAB_REDIS_TEST_URL"));
        properties.add("baobab.redis.key-prefix", () -> PREFIX);
    }

    @Autowired private MockMvc mvc;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private BaobabSignIn signIn;
    @Autowired private SessionRepository<?> sessions;
    @Autowired private LettuceConnectionFactory connections;

    @Test
    void sessionsLiveInRedisUnderTheSitesPrefixAndNotInTheDatabase() throws Exception {
        assertThat(sessions).isInstanceOf(RedisIndexedSessionRepository.class);
        MockHttpServletResponse login = signIn(ADMIN);
        mvc.perform(get("/api/auth/me").cookie(cookie(login))).andExpect(status().isOk()).andExpect(jsonPath("$.username").value(ADMIN));
        try (RedisConnection redis = connections.getConnection()) {
            assertThat(redis.keyCommands().exists(key(token(login)).getBytes(StandardCharsets.UTF_8))).isTrue();
        }
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM SPRING_SESSION", Integer.class)).isZero();
        mvc.perform(post("/api/auth/logout").header("Authorization", "Bearer " + token(login))).andExpect(status().isNoContent());
        mvc.perform(get("/api/auth/me").cookie(cookie(login))).andExpect(status().isUnauthorized());
    }

    @Test
    void aUsersOtherSessionsCanBeEndedOnEveryServer() throws Exception {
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
    void aSessionEndsAfterItsLongestLifetimeHoweverBusy() throws Exception {
        MockHttpServletResponse login = signIn(ADMIN);
        RedisIndexedSessionRepository redisSessions = (RedisIndexedSessionRepository) sessions;
        long thirteenHoursAgo = System.currentTimeMillis() - 13 * 3600 * 1000L;
        redisSessions.getSessionRedisOperations().opsForHash().put(key(token(login)), "creationTime", thirteenHoursAgo);

        mvc.perform(get("/api/auth/me").cookie(cookie(login))).andExpect(status().isUnauthorized());
    }

    @Test
    void aSessionThisVersionCannotReadIsSignedOut() throws Exception {
        MockHttpServletResponse login = signIn(ADMIN);
        try (RedisConnection redis = connections.getConnection()) {
            redis.hashCommands().hSet(key(token(login)).getBytes(StandardCharsets.UTF_8),
                    "sessionAttr:SPRING_SECURITY_CONTEXT".getBytes(StandardCharsets.UTF_8), new byte[] {1, 2, 3});
        }
        mvc.perform(get("/api/branding").cookie(cookie(login))).andExpect(status().isOk());
        mvc.perform(get("/api/document/User").cookie(cookie(login))).andExpect(status().isUnauthorized());
        mvc.perform(login(ADMIN).cookie(cookie(login))).andExpect(status().isOk());
    }

    private static String key(String sessionId) {
        return PREFIX + ":session:sessions:" + sessionId;
    }

    private MockHttpServletResponse signIn(String username) throws Exception {
        return mvc.perform(login(username)).andExpect(status().isOk()).andReturn().getResponse();
    }

    private static MockHttpServletRequestBuilder login(String username) {
        return post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                .content("{\"username\":\"" + username + "\",\"password\":\"right\"}");
    }

    private static Cookie cookie(MockHttpServletResponse login) {
        return login.getCookie(BaobabSessionIdResolver.COOKIE);
    }

    private static String token(MockHttpServletResponse login) throws Exception {
        return JsonPath.read(login.getContentAsString(), "$.accessToken");
    }
}
