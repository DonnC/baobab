package com.baobab.server.api;

import com.baobab.core.security.*;
import com.baobab.server.BaobabServerApplication;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.web.servlet.MockMvc;
import java.util.Map;
import java.util.Set;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(classes = BaobabServerApplication.class,
        properties = "baobab.security.development-actor-auth-enabled=false")
@AutoConfigureMockMvc @ActiveProfiles("test")
@Import(BaobabAuthenticationIntegrationTest.Provider.class)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class BaobabAuthenticationIntegrationTest {
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper mapper;
    @Test void repeatedAttemptsAreThrottledBeforeProviderAndIncludeRetryHeader() throws Exception {
        for (int i = 0; i < 10; i++) {
            mvc.perform(post("/api/auth/login").header("X-Baobab-Tenant", "tenant-alpha")
                    .contentType(MediaType.APPLICATION_JSON).content("{\"username\":\"rate-limited\",\"password\":\"wrong\"}"))
                    .andExpect(status().isUnauthorized());
        }
        mvc.perform(post("/api/auth/login").header("X-Baobab-Tenant", "tenant-alpha")
                .contentType(MediaType.APPLICATION_JSON).content("{\"username\":\" RATE-LIMITED \",\"password\":\" password \"}"))
                .andExpect(status().isTooManyRequests()).andExpect(header().exists("Retry-After"));
        mvc.perform(post("/api/auth/login").header("X-Baobab-Tenant", "default")
                .contentType(MediaType.APPLICATION_JSON).content("{\"username\":\"rate-limited\",\"password\":\" password \"}"))
                .andExpect(status().isOk());
    }
    @TestConfiguration static class Provider {
        @Bean BaobabAuthenticationProvider customProvider() {
            return request -> {
                if (!request.password().equals(" password ")) throw new BadCredentialsException("Wrong credentials");
                return new BaobabAuthenticatedUser("external-id", request.username(), "external@example.org", "External User",
                        request.username().equals("wrong-tenant") ? "default" : request.tenantId(),
                        request.username().equals("reader") ? Set.of() : Set.of("Developer"), Map.of("department", "Operations"));
            };
        }
    }
    private String login(String username) throws Exception {
        String body = mvc.perform(post("/api/auth/login").header("X-Baobab-Tenant", "tenant-alpha")
                .contentType(MediaType.APPLICATION_JSON)
                .content(mapper.writeValueAsString(Map.of("username", username, "password", " password "))))
                .andExpect(status().isOk()).andExpect(jsonPath("$.user.metadata.department").value("Operations"))
                .andReturn().getResponse().getContentAsString();
        return mapper.readTree(body).get("accessToken").asText();
    }
    @Test void customIdentityAccessesDocumentsWithoutLocalUserMirrorAndLogoutRevokesToken() throws Exception {
        String token = login("external-alice");
        mvc.perform(get("/api/auth/me").header("X-Baobab-Tenant", "tenant-alpha").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk()).andExpect(jsonPath("$.id").value("external-id"));
        mvc.perform(get("/api/document/Project").header("X-Baobab-Tenant", "tenant-alpha").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk());
        mvc.perform(get("/api/document/Project").header("X-Baobab-Tenant", "default").header("Authorization", "Bearer " + token))
                .andExpect(status().isUnauthorized());
        mvc.perform(post("/api/auth/logout").header("X-Baobab-Tenant", "tenant-alpha").header("Authorization", "Bearer " + token))
                .andExpect(status().isNoContent());
        mvc.perform(get("/api/auth/me").header("X-Baobab-Tenant", "tenant-alpha").header("Authorization", "Bearer " + token))
                .andExpect(status().isUnauthorized());
    }
    @Test void validIdentityDoesNotAutomaticallyGrantDocumentPermissions() throws Exception {
        String token = login("reader");
        mvc.perform(get("/api/document/Project").header("X-Baobab-Tenant", "tenant-alpha").header("Authorization", "Bearer " + token))
                .andExpect(status().isForbidden());
        mvc.perform(get("/api/task/portal/overview").header("X-Baobab-Tenant", "tenant-alpha").header("Authorization", "Bearer " + token))
                .andExpect(status().isForbidden());
    }
    @Test void taskPortalAssetsArePublicButReadApiRequiresAValidAuthorizedSession() throws Exception {
        mvc.perform(get("/task-portal/")).andExpect(status().isOk());
        mvc.perform(get("/api/task/portal/overview")).andExpect(status().isUnauthorized());
        String token = login("portal-operator");
        mvc.perform(get("/api/task/portal/overview").header("X-Baobab-Tenant", "tenant-alpha").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk()).andExpect(jsonPath("$.metadata.writeStrategy").value("document lifecycle"));
        mvc.perform(get("/api/task/portal/tasks").param("limit", "1000").header("X-Baobab-Tenant", "tenant-alpha").header("Authorization", "Bearer " + token))
                .andExpect(status().isBadRequest());
    }
    @Test void rejectsWrongCredentialsAndProviderTenantMismatch() throws Exception {
        for (String body : new String[]{"{\"username\":\"external-alice\",\"password\":\"wrong\"}",
                "{\"username\":\"wrong-tenant\",\"password\":\" password \"}"}) {
            mvc.perform(post("/api/auth/login").header("X-Baobab-Tenant", "tenant-alpha")
                    .contentType(MediaType.APPLICATION_JSON).content(body)).andExpect(status().isUnauthorized());
        }
    }
    @Test void emptyPasswordAndAnonymousMeAreDenied() throws Exception {
        mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                .content("{\"email\":\"alice@example.org\",\"password\":\"\"}")).andExpect(status().isBadRequest());
        mvc.perform(get("/api/auth/me")).andExpect(status().isUnauthorized());
    }
    @Test void malformedCredentialJsonDoesNotExposeItsContents() throws Exception {
        mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                .content("{\"username\":\"alice\",\"password\":never-print-this-password}"))
                .andExpect(status().isBadRequest())
                .andExpect(content().string(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("never-print-this-password"))));
    }
}
