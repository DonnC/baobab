package com.baobab.server.auth;

import com.baobab.core.Baobab;
import com.baobab.core.security.BaobabAuthenticatedUser;
import com.baobab.core.security.BaobabAuthenticationProvider;
import com.baobab.core.security.BaobabAuthenticationRequest;
import com.baobab.core.security.BaobabSecurityService;
import com.baobab.core.security.TenantContext;
import com.baobab.core.security.TenantExecution;
import com.baobab.core.service.GenericDocumentService;
import com.baobab.core.utils.BaobabConstants;
import com.baobab.server.BaobabServerApplication;
import com.jayway.jsonpath.JsonPath;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Sensitive changes wait until the signed-in person confirms it is them; the session then counts for a few minutes. */
@SpringBootTest(classes = BaobabServerApplication.class, properties = "baobab.security.development-actor-auth-enabled=false")
@AutoConfigureMockMvc
@ActiveProfiles("test")
class IdentityConfirmationIntegrationTest {
    private static final String ADMIN = BaobabSecurityService.ADMIN_EMAIL;
    private static final String RIGHT = "the-right-password";

    @Autowired MockMvc mvc;
    @MockitoBean BaobabAuthenticationProvider people;
    @Autowired GenericDocumentService documents;

    @Test
    void aSensitiveChangeWaitsForARecentConfirmation() throws Exception {
        when(people.authenticate(any())).thenAnswer(call -> {
            BaobabAuthenticationRequest request = call.getArgument(0);
            if (!RIGHT.equals(request.password())) throw new BadCredentialsException("wrong");
            return new BaobabAuthenticatedUser(ADMIN, ADMIN, ADMIN, "Admin", "default", Set.of(BaobabSecurityService.ROLE_SYSTEM_MANAGER), Map.of());
        });
        // System Settings' announcement may be internal: nobody signed out reads it.
        mvc.perform(get("/api/system/settings")).andExpect(status().isUnauthorized());
        Cookie session = mvc.perform(post("/api/auth/login").contentType("application/json")
                        .content("{\"username\":\"" + ADMIN + "\",\"password\":\"" + RIGHT + "\"}"))
                .andExpect(status().isOk()).andReturn().getResponse().getCookie("baobab_session");
        Cookie xsrf = mvc.perform(get("/api/auth/me").cookie(session)).andReturn().getResponse().getCookie("XSRF-TOKEN");

        mvc.perform(signed(get("/api/auth/confirm"), session, xsrf)).andExpect(status().isOk()).andExpect(jsonPath("$.until").doesNotExist());
        // Nothing sensitive happens before confirming; the code tells Desk to open the confirmation page.
        mvc.perform(signed(post("/api/system/apps/no-such-app/disable"), session, xsrf))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("BB-17"));

        mvc.perform(signed(post("/api/auth/confirm").contentType("application/json").content("{\"password\":\"wrong\"}"), session, xsrf))
                .andExpect(status().isForbidden());
        String until = JsonPath.read(mvc.perform(signed(post("/api/auth/confirm").contentType("application/json")
                        .content("{\"password\":\"" + RIGHT + "\"}"), session, xsrf))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString(), "$.until");
        assertThat(Duration.between(Instant.now(), Instant.parse(until))).isBetween(Duration.ofMinutes(4), Duration.ofMinutes(5));

        // Confirmed: the change goes on to its own checks (here, the app does not exist).
        String answer = mvc.perform(signed(post("/api/system/apps/no-such-app/disable"), session, xsrf)).andReturn().getResponse().getContentAsString();
        assertThat(answer).doesNotContain("BB-17");

        // A shorter setting applies to a confirmation already given.
        TenantContext.runAs(new TenantExecution("default", ADMIN, Set.of(BaobabSecurityService.ROLE_SYSTEM_MANAGER), true), () -> {
            var settings = Baobab.single(BaobabConstants.Resources.SYSTEM_SETTINGS);
            settings.getData().put("confirmation_minutes", "1");
            documents.save(settings);
        });
        try {
            String shorter = JsonPath.read(mvc.perform(signed(get("/api/auth/confirm"), session, xsrf))
                    .andExpect(status().isOk()).andReturn().getResponse().getContentAsString(), "$.until");
            assertThat(Instant.parse(shorter)).isBefore(Instant.now().plusSeconds(61));
        } finally {
            TenantContext.runAs(new TenantExecution("default", ADMIN, Set.of(BaobabSecurityService.ROLE_SYSTEM_MANAGER), true), () -> {
                var settings = Baobab.single(BaobabConstants.Resources.SYSTEM_SETTINGS);
                settings.getData().put("confirmation_minutes", "5");
                documents.save(settings);
            });
        }
    }

    @Test
    void aProgramWithoutASessionCannotConfirmOrMakeTheChange() throws Exception {
        mvc.perform(post("/api/auth/confirm").contentType("application/json").content("{\"password\":\"x\"}"))
                .andExpect(result -> assertThat(result.getResponse().getStatus()).isIn(401, 403));
    }

    private static MockHttpServletRequestBuilder signed(MockHttpServletRequestBuilder request, Cookie session, Cookie xsrf) {
        return request.cookie(session, xsrf).header("X-XSRF-TOKEN", xsrf.getValue());
    }
}
