package com.baobab.server.api;

import com.baobab.core.security.BaobabAuthenticatedUser;
import com.baobab.core.security.BaobabAuthenticationProvider;
import com.baobab.core.security.BaobabSecurityService;
import com.baobab.core.security.BaobabSignInChallenge;
import com.baobab.core.security.BaobabTokenAuthenticator;
import com.baobab.server.BaobabServerApplication;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Apps plug in a second sign-in step and tokens issued by another system. */
@SpringBootTest(classes = BaobabServerApplication.class)
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(BaobabSignInExtensionsIntegrationTest.Identity.class)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class BaobabSignInExtensionsIntegrationTest {

    private static final String TENANT = "default";

    @Autowired private MockMvc mvc;
    @Autowired private ObjectMapper mapper;

    @TestConfiguration
    static class Identity {
        /** A password, then a one-time code. */
        @Bean
        BaobabAuthenticationProvider passwordThenCode() {
            return request -> {
                if (!"correct horse".equals(request.password())) throw new BadCredentialsException("Wrong credentials");
                if (!"246810".equals(request.factors().get("otp")))
                    throw new BaobabSignInChallenge("otp", Map.of("sent_to", "+263 77 *** **12"));
                return admin();
            };
        }

        /** Tokens issued by a partner identity service: recognised by prefix, rejected when expired. */
        @Bean
        BaobabTokenAuthenticator partnerTokens() {
            return (token, tenant) -> {
                if (!token.startsWith("partner.")) return Optional.empty();
                if (!"partner.valid".equals(token)) throw new IllegalArgumentException("Expired partner token");
                return Optional.of(admin());
            };
        }

        private static BaobabAuthenticatedUser admin() {
            return new BaobabAuthenticatedUser(BaobabSecurityService.ADMIN_EMAIL, BaobabSecurityService.ADMIN_EMAIL,
                    BaobabSecurityService.ADMIN_EMAIL, null, TENANT, Set.of(BaobabSecurityService.ROLE_SYSTEM_MANAGER),
                    Map.of("source", "partner"));
        }
    }

    @Test
    void aProviderCanAskForASecondStep() throws Exception {
        signIn(Map.of("username", "admin@baobab.local", "password", "correct horse"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.challenge").value("otp"))
                .andExpect(jsonPath("$.details.sent_to").value("+263 77 *** **12"));
        signIn(Map.of("username", "admin@baobab.local", "password", "correct horse", "factors", Map.of("otp", "000000")))
                .andExpect(status().isUnauthorized());
        signIn(Map.of("username", "admin@baobab.local", "password", "correct horse", "factors", Map.of("otp", "246810")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.accessToken").isNotEmpty());
    }

    @Test
    void tokensFromAnotherSystemAreAcceptedOnlyWhenAnAuthenticatorVouchesForThem() throws Exception {
        withBearer("partner.valid").andExpect(status().isOk());
        withBearer("partner.expired").andExpect(status().isUnauthorized());
        withBearer("unknown-token").andExpect(status().isUnauthorized());
    }

    private ResultActions signIn(Map<String, Object> body) throws Exception {
        return mvc.perform(post("/api/auth/login").header("X-Baobab-Tenant", TENANT)
                .contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(body)));
    }

    private ResultActions withBearer(String token) throws Exception {
        return mvc.perform(get("/api/document/Task").header("X-Baobab-Tenant", TENANT)
                .header("Authorization", "Bearer " + token));
    }
}
