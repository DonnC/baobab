package com.baobab.server.api;

import com.baobab.core.security.BaobabSecurityService;
import com.baobab.server.BaobabServerApplication;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import java.util.Map;
import java.util.UUID;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Local accounts: administrators set passwords, users change their own, and only the newest one signs in. */
@SpringBootTest(classes = BaobabServerApplication.class,
        properties = "baobab.security.authentication.local.enabled=true")
@AutoConfigureMockMvc
@ActiveProfiles("test")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class BaobabPasswordIntegrationTest {

    private static final String TENANT = "default";
    private static final String ADMIN = BaobabSecurityService.ADMIN_EMAIL;

    @Autowired private MockMvc mvc;
    @Autowired private ObjectMapper mapper;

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
        changePassword(token, "copper-river-ledger-42", "granite-harbour-77-lamp").andExpect(status().isNoContent());

        signIn(email, "copper-river-ledger-42").andExpect(status().isUnauthorized());
        signIn(email, "granite-harbour-77-lamp").andExpect(status().isOk());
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
