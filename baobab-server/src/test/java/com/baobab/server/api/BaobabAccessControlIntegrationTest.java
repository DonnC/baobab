package com.baobab.server.api;

import com.baobab.core.Baobab;
import com.baobab.core.exception.BaobabPermissionDeniedException;
import com.baobab.core.security.BaobabAuthenticatedUser;
import com.baobab.core.security.BaobabAuthenticationProvider;
import com.baobab.core.security.BaobabSecurityService;
import com.baobab.core.security.TenantContext;
import com.baobab.core.security.TenantExecution;
import com.baobab.server.BaobabServerApplication;
import com.baobab.server.auth.BaobabSessionCookie;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jayway.jsonpath.JsonPath;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Day-to-day access control: scoped grants, live user state, secrets and the browser session cookie. */
@SpringBootTest(classes = BaobabServerApplication.class)
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(BaobabAccessControlIntegrationTest.LocalUsers.class)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class BaobabAccessControlIntegrationTest {

    private static final String TENANT = "default";
    private static final String ADMIN = BaobabSecurityService.ADMIN_EMAIL;
    private static final String PASSWORD = "correct horse";

    @Autowired private MockMvc mvc;
    @Autowired private ObjectMapper mapper;

    /** Signs in any existing local user with one password, as local credentials would. */
    @TestConfiguration
    static class LocalUsers {
        @Bean
        BaobabAuthenticationProvider localUsersProvider() {
            return request -> {
                if (!PASSWORD.equals(request.password())) throw new BadCredentialsException("Wrong credentials");
                return new BaobabAuthenticatedUser(request.username(), request.username(), request.username(), null,
                        request.tenantId(), Set.of(), Map.of("source", BaobabSecurityService.LOCAL_IDENTITY_SOURCE));
            };
        }
    }

    @Test
    void designRightsOnOneDocumentDoNotOpenOtherDocumentsRecords() throws Exception {
        String suffix = suffix();
        String roleId = createRole("Task Designer " + suffix);
        createRule(roleId, "\"document_type\": \"Task\", \"can_design\": true");
        String email = createUser("designer-" + suffix, roleId);

        asActor(get("/api/core/document/Task/authoring"), email).andExpect(status().isOk());
        asActor(get("/api/core/document/Task/schema"), email).andExpect(status().isOk());
        asActor(get("/api/core/document/User/authoring"), email).andExpect(status().isForbidden());
        asActor(get("/api/document/User"), email).andExpect(status().isForbidden());
        asActor(get("/api/document/Task"), email).andExpect(status().isForbidden());
    }

    @Test
    void writeImpliesReadAndOneRolePermitsEachTargetOnce() throws Exception {
        String roleId = createRole("Task Editor " + suffix());
        asActor(post("/api/document/RolePermission").contentType(MediaType.APPLICATION_JSON)
                .content(rule(roleId, "\"document_type\": \"Task\", \"has_write\": true")), ADMIN)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.has_read").value(true))
                .andExpect(jsonPath("$.module").value("task"));
        asActor(post("/api/document/RolePermission").contentType(MediaType.APPLICATION_JSON)
                .content(rule(roleId, "\"document_type\": \"Task\", \"has_delete\": true")), ADMIN)
                .andExpect(status().isBadRequest());
    }

    @Test
    void secretHashesAreNeverReturned() throws Exception {
        asActor(get("/api/document/User/" + BaobabSecurityService.DEVELOPER_EMAIL), ADMIN)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.client_id").exists())
                .andExpect(jsonPath("$.client_secret_hash").doesNotExist());
        asActor(get("/api/document/User"), ADMIN)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$..client_secret_hash").isEmpty());
    }

    @Test
    void permissionChangesAndDisablingApplyToOpenSessions() throws Exception {
        String suffix = suffix();
        String roleId = createRole("Late Reader " + suffix);
        String email = createUser("session-" + suffix, roleId);
        String token = signIn(email);

        withBearer(get("/api/document/Task"), token).andExpect(status().isForbidden());
        createRule(roleId, "\"document_type\": \"Task\", \"has_read\": true");
        withBearer(get("/api/document/Task"), token).andExpect(status().isOk());

        asActor(put("/api/document/User/" + email).contentType(MediaType.APPLICATION_JSON)
                .content("{\"enabled\": false}"), ADMIN).andExpect(status().isOk());
        withBearer(get("/api/auth/me"), token).andExpect(status().isUnauthorized());
    }

    @Test
    void browserSessionCookieSurvivesReloadAndRefusesCrossSiteWrites() throws Exception {
        String suffix = suffix();
        String roleId = createRole("Cookie Writer " + suffix);
        createRule(roleId, "\"document_type\": \"Task\", \"has_read\": true, \"has_create\": true");
        String email = createUser("cookie-" + suffix, roleId);

        MvcResult login = mvc.perform(post("/api/auth/login").header("X-Baobab-Tenant", TENANT)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.of("username", email, "password", PASSWORD))))
                .andExpect(status().isOk()).andReturn();
        String setCookie = login.getResponse().getHeader(HttpHeaders.SET_COOKIE);
        assertThat(setCookie).contains(BaobabSessionCookie.NAME + "=", "HttpOnly", "SameSite=Strict");
        Cookie session = new Cookie(BaobabSessionCookie.NAME, JsonPath.read(login.getResponse().getContentAsString(), "$.accessToken"));

        mvc.perform(get("/api/auth/me").cookie(session).header("X-Baobab-Tenant", TENANT))
                .andExpect(status().isOk()).andExpect(jsonPath("$.username").value(email));
        String task = "{\"subject\": \"From the browser\"}";
        mvc.perform(post("/api/document/Task").cookie(session).contentType(MediaType.APPLICATION_JSON).content(task))
                .andExpect(status().isForbidden());
        mvc.perform(post("/api/document/Task").cookie(session).header("X-Baobab-Tenant", TENANT)
                        .header("Origin", "https://elsewhere.example").header("Host", "localhost")
                        .contentType(MediaType.APPLICATION_JSON).content(task))
                .andExpect(status().isForbidden());
        mvc.perform(post("/api/document/Task").cookie(session).header("X-Baobab-Tenant", TENANT)
                        .header("Sec-Fetch-Site", "cross-site").contentType(MediaType.APPLICATION_JSON).content(task))
                .andExpect(status().isForbidden());
        mvc.perform(post("/api/document/Task").cookie(session).header("X-Baobab-Tenant", TENANT)
                        .contentType(MediaType.APPLICATION_JSON).content(task))
                .andExpect(status().isCreated());
        // Behind a proxy that rewrites Host, as the Desk dev server does.
        mvc.perform(post("/api/document/Task").cookie(session).header("X-Baobab-Tenant", TENANT)
                        .header("Origin", "http://127.0.0.1:4200").header("Host", "127.0.0.1:8080")
                        .header("Sec-Fetch-Site", "same-site")
                        .contentType(MediaType.APPLICATION_JSON).content(task))
                .andExpect(status().isCreated());

        MvcResult logout = mvc.perform(post("/api/auth/logout").cookie(session).header("X-Baobab-Tenant", TENANT))
                .andExpect(status().isNoContent()).andReturn();
        assertThat(logout.getResponse().getHeader(HttpHeaders.SET_COOKIE)).contains("Max-Age=0");
        mvc.perform(get("/api/auth/me").cookie(session).header("X-Baobab-Tenant", TENANT))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void appCodeReadsAsTheUserUnlessItAsksForSystemAccess() throws Exception {
        String email = createUser("reader-" + suffix(), createRole("No Grants " + suffix()));
        TenantContext.runAs(new TenantExecution(TENANT, email, Set.of(), false), () -> {
            assertThat(Baobab.can("User", "READ")).isFalse();
            assertThatThrownBy(() -> Baobab.get("User", ADMIN)).isInstanceOf(BaobabPermissionDeniedException.class);
            assertThat(Baobab.asSystem(() -> Baobab.get("User", ADMIN))).isPresent();
            assertThat(TenantContext.requireCurrent().userId()).isEqualTo(email);
        });
    }

    private String signIn(String email) throws Exception {
        String body = mvc.perform(post("/api/auth/login").header("X-Baobab-Tenant", TENANT)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.of("username", email, "password", PASSWORD))))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        return JsonPath.read(body, "$.accessToken");
    }

    private org.springframework.test.web.servlet.ResultActions withBearer(
            org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder request, String token) throws Exception {
        return mvc.perform(request.header("X-Baobab-Tenant", TENANT).header("Authorization", "Bearer " + token));
    }

    private org.springframework.test.web.servlet.ResultActions asActor(
            org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder request, String actor) throws Exception {
        return mvc.perform(request.header("X-Baobab-Tenant", TENANT).header("X-Baobab-Actor", actor));
    }

    private String createRole(String name) throws Exception {
        String body = asActor(post("/api/document/Role").contentType(MediaType.APPLICATION_JSON)
                .content("{\"role_name\": \"" + name + "\"}"), ADMIN)
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        return JsonPath.read(body, "$.id");
    }

    private void createRule(String roleId, String fields) throws Exception {
        asActor(post("/api/document/RolePermission").contentType(MediaType.APPLICATION_JSON)
                .content(rule(roleId, fields)), ADMIN).andExpect(status().isCreated());
    }

    private String createUser(String name, String roleId) throws Exception {
        String email = name + "@example.org";
        asActor(post("/api/document/User").contentType(MediaType.APPLICATION_JSON).content("""
                {"email": "%s", "first_name": "Test", "primary_role": "%s"}
                """.formatted(email, roleId)), ADMIN).andExpect(status().isCreated());
        return email;
    }

    private static String rule(String roleId, String fields) {
        return "{\"role\": \"" + roleId + "\", " + fields + "}";
    }

    private static String suffix() {
        return UUID.randomUUID().toString().substring(0, 8);
    }
}
