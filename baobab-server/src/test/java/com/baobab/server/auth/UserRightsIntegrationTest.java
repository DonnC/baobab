package com.baobab.server.auth;

import com.baobab.server.BaobabServerApplication;
import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.util.UUID;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Someone allowed to edit users cannot give themselves, or act with, more rights than they hold. */
@SpringBootTest(classes = BaobabServerApplication.class)
@AutoConfigureMockMvc
@ActiveProfiles("test")
class UserRightsIntegrationTest {
    private static final String TENANT = "default";
    private static final String ADMIN = "admin@baobab.local";

    @Autowired private MockMvc mvc;

    @Test
    void userEditorsStayWithinTheirOwnRoles() throws Exception {
        String s = UUID.randomUUID().toString().substring(0, 8);
        String helpdesk = createRole("Helpdesk " + s);
        grant(helpdesk);
        String clerk = createRole("Clerk " + s);
        String help = createUser("help-" + s, helpdesk);
        String peer = createUser("peer-" + s, helpdesk);
        String boss = createUser("boss-" + s, systemManager());

        // Giving yourself System Manager is refused.
        as(put("/api/document/User/" + help).contentType(MediaType.APPLICATION_JSON)
                .content("{\"primary_role\": \"" + systemManager() + "\", \"version\": " + version(help) + "}"), help)
                .andExpect(status().isForbidden());
        // Giving someone a role you do not hold is refused.
        as(put("/api/document/User/" + peer).contentType(MediaType.APPLICATION_JSON)
                .content("{\"primary_role\": \"" + clerk + "\", \"version\": " + version(peer) + "}"), help)
                .andExpect(status().isForbidden());
        // Issuing API keys for, or setting the password of, a System Manager is refused.
        as(post("/api/users/" + boss + "/api-credentials"), help).andExpect(status().isForbidden());
        as(put("/api/auth/users/" + boss + "/password").contentType(MediaType.APPLICATION_JSON)
                .content("{\"password\": \"A-long-enough-password-1\"}"), help).andExpect(status().isForbidden());
        // Disabling them is refused too.
        as(put("/api/document/User/" + boss).contentType(MediaType.APPLICATION_JSON)
                .content("{\"enabled\": false, \"version\": " + version(boss) + "}"), help).andExpect(status().isForbidden());
        // Someone with the same roles can still be managed.
        as(put("/api/document/User/" + peer).contentType(MediaType.APPLICATION_JSON)
                .content("{\"last_name\": \"Changed\", \"version\": " + version(peer) + "}"), help).andExpect(status().isOk());
        // A System Manager still manages anyone.
        as(put("/api/document/User/" + peer).contentType(MediaType.APPLICATION_JSON)
                .content("{\"primary_role\": \"" + clerk + "\", \"version\": " + version(peer) + "}"), ADMIN).andExpect(status().isOk());
    }

    private String systemManager() throws Exception {
        return JsonPath.read(as(get("/api/document/Role/System Manager"), ADMIN).andReturn().getResponse().getContentAsString(), "$.id");
    }

    private int version(String email) throws Exception {
        return ((Number) JsonPath.read(as(get("/api/document/User/" + email), ADMIN).andReturn().getResponse().getContentAsString(), "$.version")).intValue();
    }

    private String createRole(String name) throws Exception {
        return JsonPath.read(as(post("/api/document/Role").contentType(MediaType.APPLICATION_JSON)
                .content("{\"role_name\": \"" + name + "\"}"), ADMIN)
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString(), "$.id");
    }

    private void grant(String role) throws Exception {
        as(post("/api/document/RolePermission").contentType(MediaType.APPLICATION_JSON)
                .content("{\"role\": \"" + role + "\", \"has_access\": true, \"document_type\": \"User\", \"has_read\": true, \"has_write\": true}"), ADMIN)
                .andExpect(status().isCreated());
    }

    private String createUser(String name, String role) throws Exception {
        String email = name + "@example.org";
        as(post("/api/document/User").contentType(MediaType.APPLICATION_JSON).content("""
                {"email": "%s", "first_name": "%s", "primary_role": "%s"}
                """.formatted(email, name, role)), ADMIN).andExpect(status().isCreated());
        return email;
    }

    private ResultActions as(MockHttpServletRequestBuilder request, String actor) throws Exception {
        return mvc.perform(request.header("X-Baobab-Tenant", TENANT).header("X-Baobab-Actor", actor));
    }
}
