package com.baobab.server.sso;

import com.baobab.core.Baobab;
import com.baobab.core.document.BaobabDocument;
import com.baobab.core.document.ConnectedApp;
import com.baobab.core.exception.BaobabValidationException;
import com.baobab.core.security.BaobabAuthenticatedUser;
import com.baobab.core.security.BaobabAuthenticationProvider;
import com.baobab.core.security.BaobabSecurityService;
import com.baobab.core.security.BaobabSignInChallenge;
import com.baobab.core.security.BaobabSignInClaims;
import com.baobab.core.security.TenantContext;
import com.baobab.server.BaobabServerApplication;
import com.baobab.server.auth.BaobabSignIn;
import com.jayway.jsonpath.JsonPath;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.web.util.UriComponentsBuilder;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Base64;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.options;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Another application signs people in through Baobab, as a browser and the application would do it. */
@SpringBootTest(classes = BaobabServerApplication.class, properties = {
        "baobab.security.development-actor-auth-enabled=false",
        "baobab.security.login-rate-limit.account-attempts=1000", "baobab.security.login-rate-limit.address-attempts=1000"})
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(SsoIntegrationTest.People.class)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class SsoIntegrationTest {

    private static final String ADMIN = BaobabSecurityService.ADMIN_EMAIL;
    private static final String RETURN = "https://portal.example.com/callback";
    private static final String VERIFIER = "a-verifier-that-is-long-enough-for-the-standard-0123456789";

    @Autowired private MockMvc mvc;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private BaobabSignIn signIn;
    @Autowired private AppSignIns signIns;

    private final Map<String, Cookie> browser = new HashMap<>();

    @TestConfiguration
    static class People {
        @Bean
        BaobabAuthenticationProvider ssoTestPeople() {
            return request -> {
                if (!"right".equals(request.password())) throw new BadCredentialsException("Wrong");
                if (request.username().startsWith("code-") && !"123456".equals(request.factors().get("otp"))) {
                    throw new BaobabSignInChallenge("otp", Map.of("label", "Code from your phone"));
                }
                String name = request.username().replace("code-", "");
                return new BaobabAuthenticatedUser("id-of-" + name, name, name, "Person <b>", request.tenantId(), Set.of(),
                        Map.of("source", BaobabSecurityService.LOCAL_IDENTITY_SOURCE));
            };
        }

        @Bean
        BaobabSignInClaims branchClaim() {
            return (user, app, scopes, claims) -> {
                claims.put("branch", new java.util.concurrent.atomic.AtomicReference<>("Harare"));
                claims.put("sub", "someone-else");
            };
        }
    }

    @BeforeEach
    void freshBrowser() {
        browser.clear();
    }

    @Test
    void aPersonSignsInAllowsTheAppOnceAndTheAppLearnsWhoTheyAre() throws Exception {
        ConnectedApp app = app(Map.of("scopes", java.util.List.of("profile", "email", "roles")));
        String secret = secret(app);

        visit(authorize(app, "openid profile email roles")).andExpect(status().is3xxRedirection())
                .andExpect(header().string("Location", containsString("/sso/login")));
        visit("/sso/login").andExpect(status().isOk())
                .andExpect(content().string(containsString(app.getAppName())))
                .andExpect(header().string("Content-Security-Policy", containsString("frame-ancestors 'none'")))
                .andExpect(header().string("Content-Security-Policy", containsString("form-action 'self' https://portal.example.com")))
                .andExpect(header().string("X-Frame-Options", "DENY"));
        String consent = follow(follow(location(login(ADMIN, "right"))));
        assertThat(consent).contains("/sso/consent");
        String page = visit(consent).andExpect(status().isOk()).andExpect(content().string(containsString("Your email address")))
                .andReturn().getResponse().getContentAsString();

        String back = location(allow(app, page));
        assertThat(back).startsWith(RETURN + "?code=").contains("state=app-state");
        String tokens = exchange(app, secret, back).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();

        Map<String, Object> claims = claims(JsonPath.read(tokens, "$.id_token"));
        assertThat(claims).containsEntry("sub", "id-of-" + ADMIN).containsEntry("email", ADMIN).containsEntry("name", "Person <b>")
                .containsEntry("tenant", "default").containsEntry("branch", "Harare").containsEntry("nonce", "app-nonce");
        assertThat(claims.get("roles").toString()).contains(BaobabSecurityService.ROLE_SYSTEM_MANAGER);
        mvc.perform(get("/userinfo").header("Authorization", "Bearer " + JsonPath.read(tokens, "$.access_token")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.sub").value("id-of-" + ADMIN)).andExpect(jsonPath("$.email").value(ADMIN));

        // Signed in and allowed: the next time nothing is asked.
        assertThat(location(visit(authorize(app, "openid profile email")))).startsWith(RETURN + "?code=");
    }

    @Test
    void aCodeNeedsTheSecretAndTheVerifierAndWorksOnce() throws Exception {
        ConnectedApp app = trusted(Map.of());
        String secret = secret(app);
        signInTo(app, "openid");
        String first = location(visit(authorize(app, "openid")));

        exchange(app, "wrong", first).andExpect(status().isUnauthorized());
        mvc.perform(token(app, secret).param("grant_type", "authorization_code").param("code", code(first))
                .param("redirect_uri", RETURN).param("code_verifier", "x".repeat(60))).andExpect(status().isBadRequest());
        String second = location(visit(authorize(app, "openid")));
        exchange(app, secret, second).andExpect(status().isOk());
        exchange(app, secret, second).andExpect(status().isBadRequest());
        // Without a challenge the app is sent away at once.
        assertThat(location(visit("/oauth2/authorize?response_type=code&scope=openid&client_id=" + app.getClientId()
                + "&redirect_uri=" + RETURN))).contains("error=invalid_request");
    }

    @Test
    void anUnregisteredAddressIsNeverRedirectedTo() throws Exception {
        ConnectedApp app = trusted(Map.of());
        visit(authorize(app, "openid").replace("portal.example.com", "evil.example.com"))
                .andExpect(status().isBadRequest()).andExpect(header().doesNotExist("Location"))
                .andExpect(content().string(containsString("Cannot continue")));
        visit(authorize(app, "openid").replace(app.getClientId(), "default.unknown")).andExpect(status().isBadRequest());
    }

    @Test
    void cancellingSendsThePersonBackWithoutACode() throws Exception {
        ConnectedApp app = app(Map.of());
        String consent = signInTo(app, "openid profile");
        String page = visit(consent).andReturn().getResponse().getContentAsString();

        assertThat(location(submit("/oauth2/authorize", Map.of("client_id", app.getClientId(), "state", hidden(page, "state")))))
                .startsWith(RETURN + "?error=access_denied");
    }

    @Test
    void theSignInFormNeedsItsTokenAndKeepsNoPassword() throws Exception {
        visit("/sso/login");
        mvc.perform(with(post("/sso/login")).param("username", ADMIN).param("password", "right")).andExpect(status().isForbidden());
        login(ADMIN, "wrong-password").andExpect(status().isUnauthorized())
                .andExpect(content().string(containsString("not right"))).andExpect(content().string(not(containsString("wrong-password"))));
        login("\"><script>alert(1)</script>", "wrong").andExpect(content().string(not(containsString("<script>"))));
    }

    @Test
    void aSecondStepAsksForTheCodeWithoutShowingThePassword() throws Exception {
        visit("/sso/login");
        String page = login("code-" + ADMIN, "right").andExpect(content().string(containsString("Code from your phone")))
                .andExpect(content().string(not(containsString("value=\"right\"")))).andReturn().getResponse().getContentAsString();
        Map<String, String> answer = new LinkedHashMap<>(Map.of("username", "code-" + ADMIN, "kept", hidden(page, "kept"),
                "challenge", "otp", "answer", "000000"));
        submit("/sso/login", answer).andExpect(status().isUnauthorized()).andExpect(content().string(containsString("That code is not right")));
        answer.put("answer", "123456");
        assertThat(location(submit("/sso/login", answer))).endsWith("/sso/apps");
    }

    @Test
    void anAppMayUseTheApiAsThePersonUntilTheyTakeThatBack() throws Exception {
        ConnectedApp reader = trusted(Map.of("scopes", java.util.List.of("profile")));
        ConnectedApp user = trusted(Map.of("scopes", java.util.List.of("profile", "api")));
        String secret = secret(user), readerSecret = secret(reader);
        signInTo(user, "openid");
        String tokens = exchange(user, secret, location(visit(authorize(user, "openid api")))).andReturn().getResponse().getContentAsString();
        String access = JsonPath.read(tokens, "$.access_token"), refresh = JsonPath.read(tokens, "$.refresh_token");
        String other = JsonPath.read(exchange(reader, readerSecret, location(visit(authorize(reader, "openid profile"))))
                .andReturn().getResponse().getContentAsString(), "$.access_token");

        api(access).andExpect(status().isOk());
        api(other).andExpect(status().isUnauthorized());
        api(JsonPath.read(tokens, "$.id_token")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/document/User").header("Authorization", "Bearer " + access).header("X-Baobab-Tenant", "acme"))
                .andExpect(status().isUnauthorized());
        visit(authorize(reader, "openid api")).andExpect(header().string("Location", containsString("error=invalid_scope")));

        String list = visit("/sso/apps").andExpect(content().string(containsString(user.getAppName()))).andReturn().getResponse().getContentAsString();
        assertThat(list).contains(reader.getAppName());
        assertThat(list).contains("Everything you can see and change");
        submit("/sso/apps/remove", Map.of("app", user.getClientId())).andExpect(status().is3xxRedirection());
        api(access).andExpect(status().isUnauthorized());
        refresh(user, secret, refresh).andExpect(status().isBadRequest());
    }

    @Test
    void aServerAppCallsAsItsServiceUserWithClientCredentials() throws Exception {
        // What Desk saves in the Acts As link: the user's id.
        String adminUser = system(() -> Baobab.service(com.baobab.core.document.BaobabDocument.class).getList("User",
                java.util.List.of(new com.baobab.core.persistence.FilterCriterion("email", com.baobab.core.persistence.SqlFilterOperator.EQ, ADMIN)), 1, 0)
                .getFirst().getId().toString());
        ConnectedApp service = app(Map.of("scopes", java.util.List.of("api", "profile"), "service_user", adminUser));
        String secret = secret(service);
        var answer = mvc.perform(token(service, secret).param("grant_type", "client_credentials")).andReturn().getResponse();
        assertThat(answer.getStatus()).as(answer.getContentAsString()).isEqualTo(200);
        String tokens = answer.getContentAsString();
        assertThat(tokens).doesNotContain("refresh_token").doesNotContain("id_token");
        String access = JsonPath.read(tokens, "$.access_token");
        api(access).andExpect(status().isOk());
        mvc.perform(token(service, "wrong").param("grant_type", "client_credentials")).andExpect(status().isUnauthorized());

        enable(service, false);
        api(access).andExpect(status().isUnauthorized());
        enable(service, true);
        api(access).andExpect(status().isOk());

        // The audit names the app and records a machine, not the service user as a person (a refused write is audited).
        mvc.perform(post("/api/document/AuditEvent").header("Authorization", "Bearer " + access)
                .contentType("application/json").content("{}")).andExpect(status().is4xxClientError());
        java.util.function.Supplier<java.util.List<com.baobab.core.document.BaobabDocument>> audited = () -> system(() ->
                Baobab.service(com.baobab.core.document.BaobabDocument.class).getList("AuditEvent",
                java.util.List.of(new com.baobab.core.persistence.FilterCriterion("connected_app",
                        com.baobab.core.persistence.SqlFilterOperator.LIKE, "%" + service.getClientId() + "%")), 5, 0));
        org.awaitility.Awaitility.await().atMost(java.time.Duration.ofSeconds(5)).until(() -> !audited.get().isEmpty());
        assertThat(audited.get()).allSatisfy(event -> {
            assertThat(String.valueOf(event.fieldValue("connected_app"))).endsWith("· client_credentials");
            assertThat(event.fieldValue("actor_kind")).isEqualTo("MACHINE");
        });

        // A token asked for without the API, and a revoked one, no longer call it.
        String narrow = JsonPath.read(mvc.perform(token(service, secret).param("grant_type", "client_credentials").param("scope", "profile"))
                .andReturn().getResponse().getContentAsString(), "$.access_token");
        api(narrow).andExpect(status().isUnauthorized());
        mvc.perform(post("/oauth2/revoke").header("Authorization", "Basic " + Base64.getEncoder().encodeToString(
                (service.getClientId() + ":" + secret).getBytes(StandardCharsets.UTF_8))).param("token", access)
                .param("token_type_hint", "access_token")).andExpect(status().isOk());
        api(access).andExpect(status().isUnauthorized());

        // Without a service user, or without API, an app gets no token of its own.
        ConnectedApp person = app(Map.of("scopes", java.util.List.of("api")));
        mvc.perform(token(person, secret(person)).param("grant_type", "client_credentials")).andExpect(status().isBadRequest());
        assertThatThrownBy(() -> app(Map.of("scopes", java.util.List.of("profile"), "service_user", adminUser)))
                .hasMessageContaining("Acts As needs API or Read-only API");
    }

    @Test
    void aRefreshTokenWorksOnceAndEndsWithThePersonsAccessOrTheirPassword() throws Exception {
        ConnectedApp app = trusted(Map.of());
        String secret = secret(app);
        signInTo(app, "openid");
        String tokens = exchange(app, secret, location(visit(authorize(app, "openid")))).andReturn().getResponse().getContentAsString();
        String first = JsonPath.read(tokens, "$.refresh_token");
        String second = JsonPath.read(refresh(app, secret, first).andExpect(status().isOk()).andReturn().getResponse().getContentAsString(), "$.refresh_token");
        refresh(app, secret, first).andExpect(status().isBadRequest());

        enable(app, false);
        refresh(app, secret, second).andExpect(status().isUnauthorized());
        enable(app, true);
        signIn.endSessions("default", ADMIN, null);
        refresh(app, secret, second).andExpect(status().isBadRequest());
    }

    @Test
    void onlyPeopleWithTheAppsRoleGetIn() throws Exception {
        BaobabDocument role = system(() -> Baobab.create("Role", Map.of("role_name", "Auditors only")));
        ConnectedApp app = trusted(Map.of("role", role.getId().toString()));
        visit(authorize(app, "openid"));
        String back = location(login(ADMIN, "right"));

        visit(path(back)).andExpect(status().isForbidden()).andExpect(content().string(containsString("may not use")));
    }

    @Test
    void theSessionOfAnotherWorkspaceIsNotEnough() throws Exception {
        visit("/sso/login");
        login(ADMIN, "right");
        ConnectedApp app = TenantContext.callAs(TenantContext.system("acme"), () -> create(Map.of("ask_consent", false)));

        assertThat(app.getClientId()).startsWith("acme.");
        assertThat(location(visit(authorize(app, "openid")))).contains("/sso/login");
    }

    @Test
    void aBrowserAppHasNoSecretAndMayCallFromItsOwnPage() throws Exception {
        ConnectedApp app = trusted(Map.of("app_type", ConnectedApp.BROWSER));
        assertThatThrownBy(() -> secret(app)).isInstanceOf(BaobabValidationException.class);
        mvc.perform(options("/oauth2/token").header("Origin", "https://portal.example.com").header("Access-Control-Request-Method", "POST"))
                .andExpect(header().string("Access-Control-Allow-Origin", "*")).andExpect(header().doesNotExist("Access-Control-Allow-Credentials"));
        mvc.perform(options("/oauth2/authorize").header("Origin", "https://portal.example.com").header("Access-Control-Request-Method", "POST"))
                .andExpect(header().doesNotExist("Access-Control-Allow-Origin"));
        signInTo(app, "openid");
        String back = location(visit(authorize(app, "openid")));

        mvc.perform(post("/oauth2/token").header("Origin", "https://portal.example.com").param("grant_type", "authorization_code")
                        .param("client_id", app.getClientId()).param("code", code(back)).param("redirect_uri", RETURN).param("code_verifier", VERIFIER))
                .andExpect(status().isOk()).andExpect(jsonPath("$.id_token").exists()).andExpect(jsonPath("$.refresh_token").doesNotExist());
    }

    @Test
    void signingOutOfTheAppSignsOutOfBaobabAndReturnsOnlyToARegisteredAddress() throws Exception {
        ConnectedApp app = trusted(Map.of("logout_uris", "https://portal.example.com/bye"));
        String secret = secret(app);
        signInTo(app, "openid");
        String id = JsonPath.read(exchange(app, secret, location(visit(authorize(app, "openid")))).andReturn().getResponse().getContentAsString(), "$.id_token");

        visit("/connect/logout?id_token_hint=" + id + "&post_logout_redirect_uri=https://evil.example.com").andExpect(status().isBadRequest());
        assertThat(location(visit("/connect/logout?id_token_hint=" + id + "&post_logout_redirect_uri=https://portal.example.com/bye&state=s")))
                .isEqualTo("https://portal.example.com/bye?state=s");
        assertThat(location(visit(authorize(app, "openid")))).contains("/sso/login");
    }

    @Test
    void anotherAccountStartsTheSameRequestAgain() throws Exception {
        ConnectedApp app = app(Map.of());
        String page = visit(signInTo(app, "openid profile")).andReturn().getResponse().getContentAsString();

        String again = location(submit("/sso/switch", Map.of("state", hidden(page, "state"))));
        assertThat(again).contains("/oauth2/authorize?").contains("code_challenge=").contains("state=app-state");
        browser.remove("baobab_session");
        assertThat(location(visit(again))).contains("/sso/login");
    }

    @Test
    void addressesMustBeExactAndSafeAndSecretsStayHidden() throws Exception {
        for (String address : new String[]{"http://portal.example.com", "https://*.example.com", "https://a.example.com/#x",
                "javascript:alert(1)", "https://user@example.com", "not an address"}) {
            assertThatThrownBy(() -> app(Map.of("redirect_uris", address))).as(address).isInstanceOf(BaobabValidationException.class);
        }
        assertThat(app(Map.of("redirect_uris", "http://localhost:3000/callback")).getClientId()).startsWith("default.");
        ConnectedApp app = app(Map.of());
        secret(app);
        visit("/sso/login");
        login(ADMIN, "right");
        visit("/api/document/ConnectedApp/" + app.getName()).andExpect(status().isOk())
                .andExpect(content().string(containsString(app.getClientId()))).andExpect(content().string(not(containsString("bcrypt"))));
    }

    @Test
    void askingForMoreThanTheAppMaySeeSaysWhatToTick() throws Exception {
        ConnectedApp portal = app(Map.of("app_type", ConnectedApp.BROWSER));
        String back = location(visit(authorize(portal, "openid profile api")));
        assertThat(back).startsWith(RETURN + "?error=invalid_scope");
        assertThat(java.net.URLDecoder.decode(back, java.nio.charset.StandardCharsets.UTF_8))
                .contains("under May Use in Connected Apps: Everything the person can, through the API.").doesNotContain("Name;");
        assertThat(system(() -> Baobab.connectedApps().setup(portal.getName())).problems())
                .anyMatch(problem -> problem.contains("Everything the person can, through the API"));
    }

    @Test
    void theSetupSaysWhatToEnterAndWhatIsMissing() throws Exception {
        ConnectedApp server = app(Map.of());
        var before = system(() -> Baobab.connectedApps().setup(server.getName()));
        assertThat(before.problems()).anyMatch(problem -> problem.contains("no secret yet"));
        String secret = secret(server);

        login(ADMIN, "right");
        visit("/api/connected-apps/" + server.getName() + "/setup").andExpect(status().isOk())
                .andExpect(jsonPath("$.issuer").value("http://localhost"))
                .andExpect(jsonPath("$.discovery").value("http://localhost/.well-known/openid-configuration"))
                .andExpect(jsonPath("$.client_id").value(server.getClientId()))
                .andExpect(jsonPath("$.scopes").value("openid profile email"))
                .andExpect(jsonPath("$.problems").isEmpty())
                .andExpect(jsonPath("$.examples[*].label").value(org.hamcrest.Matchers.contains("Spring Boot", "Node.js", "Python (FastAPI)", "Any other application")))
                .andExpect(jsonPath("$.examples[2].code").value(containsString("client_id=\"" + server.getClientId() + "\"")))
                .andExpect(jsonPath("$.examples[2].code").value(containsString("\"code_challenge_method\": \"S256\"")))
                .andExpect(jsonPath("$.examples[0].code").value(containsString("client-id: " + server.getClientId())))
                .andExpect(content().string(org.hamcrest.Matchers.not(containsString(secret))));

        ConnectedApp browserApp = app(Map.of("app_type", ConnectedApp.BROWSER, "scopes", java.util.List.of("profile", "api")));
        visit("/api/connected-apps/" + browserApp.getName() + "/setup")
                .andExpect(jsonPath("$.problems[0]").value(containsString("https://portal.example.com may not call the API yet")))
                .andExpect(jsonPath("$.examples[0].code").value(containsString("signInWithBaobab")));

        // The person's own list, and taking access back, without the page.
        String consent = location(visit(authorize(server, "openid profile")));
        allow(server, visit(consent).andReturn().getResponse().getContentAsString());
        visit("/api/connected-apps/mine").andExpect(jsonPath("$[?(@.client_id=='" + server.getClientId() + "')].name").value(server.getAppName()));
        system(() -> { Baobab.connectedApps().withdraw(server.getName(), ADMIN); return null; });
        visit("/api/connected-apps/mine").andExpect(jsonPath("$[?(@.client_id=='" + server.getClientId() + "')]").isEmpty());

        browser.clear();
        mvc.perform(get("/api/connected-apps/" + server.getName() + "/setup")).andExpect(status().isUnauthorized());
    }

    @Test
    void thePublishedKeysHoldNothingPrivateAndUnfinishedSignInsAreRemoved() throws Exception {
        visit(authorize(trusted(Map.of()), "openid"));
        mvc.perform(get("/oauth2/jwks")).andExpect(status().isOk()).andExpect(jsonPath("$.keys[0].kid").exists())
                .andExpect(jsonPath("$.keys[0].d").doesNotExist());
        mvc.perform(get("/.well-known/openid-configuration")).andExpect(status().isOk())
                .andExpect(jsonPath("$.authorization_endpoint").value("http://localhost/oauth2/authorize"));
        assertThat(jdbc.queryForObject("SELECT sealed_key FROM baobab_signing_keys FETCH FIRST 1 ROW ONLY", String.class)).startsWith("bsec:");

        visit(signInTo(app(Map.of()), "openid profile"));
        jdbc.update("UPDATE oauth2_authorization SET created_at = ? WHERE state IS NOT NULL",
                java.sql.Timestamp.from(java.time.Instant.now().minus(java.time.Duration.ofDays(2))));
        signIns.removeExpired();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM oauth2_authorization WHERE state IS NOT NULL", Integer.class)).isZero();
    }

    // ---- what the browser and the application do

    @Test
    void aReadOnlyTokenReadsButChangesNothingAndNamesBaobabsApiAsItsAudience() throws Exception {
        ConnectedApp app = trusted(Map.of("scopes", java.util.List.of("profile", "api.read")));
        String secret = secret(app);
        signInTo(app, "openid");
        String access = JsonPath.read(exchange(app, secret, location(visit(authorize(app, "openid api.read"))))
                .andReturn().getResponse().getContentAsString(), "$.access_token");
        api(access).andExpect(status().isOk());
        assertThat(String.valueOf(claims(access).get("aud"))).contains("baobab-api").contains(app.getClientId());
        mvc.perform(post("/api/document/Role").header("Authorization", "Bearer " + access).contentType("application/json").content("{}"))
                .andExpect(status().isForbidden()).andExpect(content().string(containsString("may only read")));
    }

    @Test
    void anAppLimitedToSomeDocumentsReachesOnlyThoseWhateverItsUserMayDo() throws Exception {
        ConnectedApp service = app(Map.of("scopes", java.util.List.of("api.read"), "service_user", adminId(), "redirect_uris", "",
                "document_types", java.util.List.of("Role")));
        String access = JsonPath.read(mvc.perform(token(service, secret(service)).param("grant_type", "client_credentials"))
                .andReturn().getResponse().getContentAsString(), "$.access_token");
        // The service user is an administrator, yet the token reaches Roles only.
        mvc.perform(get("/api/resource/Role").header("Authorization", "Bearer " + access)).andExpect(status().isOk());
        mvc.perform(get("/api/resource/PrintLayout").header("Authorization", "Bearer " + access)).andExpect(status().isForbidden());
        mvc.perform(get("/api/resource/WebPage").header("Authorization", "Bearer " + access)).andExpect(status().isForbidden());

        assertThatThrownBy(() -> app(Map.of("scopes", java.util.List.of("api.read"), "service_user", adminId(), "redirect_uris", "",
                "document_types", java.util.List.of("NoSuchThing")))).hasMessageContaining("no document type named NoSuchThing");
        assertThatThrownBy(() -> app(Map.of("scopes", java.util.List.of("profile"), "document_types", java.util.List.of("Role"))))
                .hasMessageContaining("Only These Documents needs API");
    }

    @Test
    void aServiceOnlyAppNeedsNoReturnAddressAndItsPreviousSecretWorksUntilItsTimeRunsOut() throws Exception {
        ConnectedApp service = app(Map.of("scopes", java.util.List.of("api.read"), "service_user", adminId(), "redirect_uris", ""));
        String first = secret(service), second = secret(service);
        for (String secret : java.util.List.of(first, second)) {
            var answer = mvc.perform(token(service, secret).param("grant_type", "client_credentials")).andReturn().getResponse();
            assertThat(answer.getStatus()).as(answer.getContentAsString()).isEqualTo(200);
        }
        String access = JsonPath.read(mvc.perform(token(service, second).param("grant_type", "client_credentials"))
                .andReturn().getResponse().getContentAsString(), "$.access_token");
        api(access).andExpect(status().isOk());
        mvc.perform(post("/api/document/Role").header("Authorization", "Bearer " + access).contentType("application/json").content("{}"))
                .andExpect(status().isForbidden());

        // Nobody signs in through it.
        assertThat(visit(authorize(service, "openid")).andReturn().getResponse().getStatus()).isBetween(400, 499);

        // A newer secret replaces the previous one, and a previous one whose time ran out stops.
        String third = secret(service);
        mvc.perform(token(service, first).param("grant_type", "client_credentials")).andExpect(status().isUnauthorized());
        mvc.perform(token(service, second).param("grant_type", "client_credentials")).andExpect(status().isOk());
        system(() -> {
            ConnectedApp saved = Baobab.service(ConnectedApp.class).getDocument("ConnectedApp", service.getName()).orElseThrow();
            saved.setPreviousSecretUntil(java.time.Instant.now().minusSeconds(1).toString());
            return Baobab.service(ConnectedApp.class).save(saved);
        });
        mvc.perform(token(service, second).param("grant_type", "client_credentials")).andExpect(status().isUnauthorized());
        mvc.perform(token(service, third).param("grant_type", "client_credentials")).andExpect(status().isOk());
    }

    @Test
    void anAppWithASignOutNoticeAddressIsToldWhenSomeoneSignsOutAndEndingAllSignInsEndsTheirTokens() throws Exception {
        var received = new java.util.concurrent.LinkedBlockingQueue<String>();
        var notices = com.sun.net.httpserver.HttpServer.create(new java.net.InetSocketAddress("127.0.0.1", 0), 0);
        notices.createContext("/signed-out", exchange -> {
            received.add(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            exchange.sendResponseHeaders(200, -1);
            exchange.close();
        });
        notices.start();
        try {
            ConnectedApp app = trusted(Map.of("scopes", java.util.List.of("profile", "api"), "app_type", ConnectedApp.SERVER,
                    "backchannel_logout_uri", "http://127.0.0.1:" + notices.getAddress().getPort() + "/signed-out"));
            String secret = secret(app);
            signInTo(app, "openid");
            String access = JsonPath.read(exchange(app, secret, location(visit(authorize(app, "openid api"))))
                    .andReturn().getResponse().getContentAsString(), "$.access_token");
            api(access).andExpect(status().isOk());

            assertThat(system(() -> Baobab.connectedApps().endSignIns(app.getName()))).isEqualTo(1);
            api(access).andExpect(status().isUnauthorized());

            String again = JsonPath.read(exchange(app, secret, location(visit(authorize(app, "openid api"))))
                    .andReturn().getResponse().getContentAsString(), "$.access_token");
            api(again).andExpect(status().isOk());
            submit("/sso/apps/remove", Map.of("app", app.getClientId())).andExpect(status().is3xxRedirection());
            String body = received.poll(5, java.util.concurrent.TimeUnit.SECONDS);
            assertThat(body).startsWith("logout_token=");
            Map<String, Object> notice = claims(java.net.URLDecoder.decode(body.substring("logout_token=".length()), StandardCharsets.UTF_8));
            assertThat(String.valueOf(notice.get("aud"))).contains(app.getClientId());
            assertThat(String.valueOf(notice.get("events"))).contains(SignOutNotices.EVENT);
            assertThat(notice.get("sub")).isNotNull();
            assertThat(notice).doesNotContainKey("nonce");
        } finally {
            notices.stop(0);
        }
    }

    private static String adminId() {
        return system(() -> Baobab.service(com.baobab.core.document.BaobabDocument.class).getList("User",
                java.util.List.of(new com.baobab.core.persistence.FilterCriterion("email", com.baobab.core.persistence.SqlFilterOperator.EQ, ADMIN)), 1, 0)
                .getFirst().getId().toString());
    }

    private ConnectedApp app(Map<String, Object> values) {
        return system(() -> create(values));
    }

    private ConnectedApp trusted(Map<String, Object> values) {
        Map<String, Object> all = new HashMap<>(values);
        all.put("ask_consent", false);
        return app(all);
    }

    private static ConnectedApp create(Map<String, Object> values) {
        Map<String, Object> all = new HashMap<>(Map.of("app_name", "Portal " + System.nanoTime(), "redirect_uris", RETURN,
                "scopes", java.util.List.of("profile", "email")));
        all.putAll(values);
        return (ConnectedApp) Baobab.create("ConnectedApp", all);
    }

    private static <T> T system(java.util.function.Supplier<T> work) {
        return TenantContext.callAs(TenantContext.system("default"), work);
    }

    private static String secret(ConnectedApp app) {
        return system(() -> Baobab.connectedApps().newSecret(app.getName()));
    }

    private static void enable(ConnectedApp app, boolean enabled) {
        system(() -> {
            ConnectedApp saved = Baobab.service(ConnectedApp.class).getDocument("ConnectedApp", app.getName()).orElseThrow();
            saved.setEnabled(enabled);
            return Baobab.service(ConnectedApp.class).save(saved);
        });
    }

    private static String authorize(ConnectedApp app, String scope) throws Exception {
        String challenge = Base64.getUrlEncoder().withoutPadding().encodeToString(
                MessageDigest.getInstance("SHA-256").digest(VERIFIER.getBytes(StandardCharsets.US_ASCII)));
        return "/oauth2/authorize?response_type=code&client_id=" + app.getClientId() + "&redirect_uri=" + RETURN + "&scope="
                + scope.replace(" ", "%20") + "&state=app-state&nonce=app-nonce&code_challenge=" + challenge + "&code_challenge_method=S256";
    }

    /** Signs in on the way to the app and returns where that leads: the consent page, or the app. */
    private String signInTo(ConnectedApp app, String scope) throws Exception {
        visit(authorize(app, scope));
        return location(visit(location(login(ADMIN, "right"))));
    }

    private String follow(String address) throws Exception {
        return address.contains("/sso/consent") || address.startsWith(RETURN) ? address : location(visit(address));
    }

    private ResultActions login(String username, String password) throws Exception {
        visit("/sso/login");
        return submit("/sso/login", Map.of("username", username, "password", password));
    }

    private ResultActions allow(ConnectedApp app, String page) throws Exception {
        MockHttpServletRequestBuilder form = with(post("/oauth2/authorize")).param("client_id", app.getClientId()).param("state", hidden(page, "state"));
        Matcher scopes = Pattern.compile("name=\"scope\" value=\"([^\"]+)\"").matcher(page);
        while (scopes.find()) form.param("scope", scopes.group(1));
        return remember(mvc.perform(form));
    }

    private ResultActions submit(String path, Map<String, String> values) throws Exception {
        String page = remember(mvc.perform(with(get("/sso/login")))).andReturn().getResponse().getContentAsString();
        MockHttpServletRequestBuilder form = with(post(path));
        // Signed in, /sso/login leads on; every page has the same token then.
        String token = page.contains("_csrf") ? hidden(page, "_csrf")
                : hidden(visit("/sso/apps").andReturn().getResponse().getContentAsString(), "_csrf");
        form.param("_csrf", token);
        values.forEach(form::param);
        return remember(mvc.perform(form));
    }

    private ResultActions visit(String address) throws Exception {
        return remember(mvc.perform(with(get(URI.create(path(address))))));
    }

    private MockHttpServletRequestBuilder with(MockHttpServletRequestBuilder request) {
        request.header("Accept", "text/html,application/json");
        return browser.isEmpty() ? request : request.cookie(browser.values().toArray(Cookie[]::new));
    }

    private ResultActions remember(ResultActions done) {
        for (Cookie cookie : done.andReturn().getResponse().getCookies()) {
            if (cookie.getMaxAge() == 0) browser.remove(cookie.getName());
            else browser.put(cookie.getName(), cookie);
        }
        return done;
    }

    private static MockHttpServletRequestBuilder token(ConnectedApp app, String secret) {
        return post("/oauth2/token").header("Authorization", "Basic " + Base64.getEncoder()
                .encodeToString((app.getClientId() + ":" + secret).getBytes(StandardCharsets.UTF_8)));
    }

    private ResultActions exchange(ConnectedApp app, String secret, String back) throws Exception {
        return mvc.perform(token(app, secret).param("grant_type", "authorization_code").param("code", code(back))
                .param("redirect_uri", RETURN).param("code_verifier", VERIFIER));
    }

    private ResultActions refresh(ConnectedApp app, String secret, String refresh) throws Exception {
        return mvc.perform(token(app, secret).param("grant_type", "refresh_token").param("refresh_token", refresh));
    }

    private ResultActions api(String token) throws Exception {
        return mvc.perform(get("/api/document/User").header("Authorization", "Bearer " + token));
    }

    private static String location(ResultActions done) {
        MockHttpServletResponse response = done.andReturn().getResponse();
        assertThat(response.getStatus()).as(String.valueOf(done.andReturn().getResolvedException())).isBetween(300, 399);
        return response.getHeader("Location");
    }

    private static String path(String address) {
        return address.replaceFirst("^http://localhost(:80)?", "");
    }

    private static String code(String back) {
        return UriComponentsBuilder.fromUriString(back).build().getQueryParams().getFirst("code");
    }

    private static String hidden(String page, String name) {
        Matcher value = Pattern.compile("name=\"" + name + "\" value=\"([^\"]*)\"").matcher(page);
        assertThat(value.find()).as(name + " in " + page).isTrue();
        return value.group(1).replace("&#61;", "=").replace("&amp;", "&");
    }

    private static Map<String, Object> claims(String token) {
        return JsonPath.read(new String(Base64.getUrlDecoder().decode(token.split("\\.")[1]), StandardCharsets.UTF_8), "$");
    }
}
