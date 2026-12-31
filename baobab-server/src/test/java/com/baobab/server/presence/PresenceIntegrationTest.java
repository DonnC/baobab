package com.baobab.server.presence;

import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.baobab.core.presence.BaobabPresence;
import com.baobab.core.realtime.RealtimePublisher;
import com.baobab.core.security.BaobabSecurityService;
import com.baobab.core.utils.BaobabConstants;
import com.baobab.server.BaobabServerApplication;
import com.jayway.jsonpath.JsonPath;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** Two people on one record see each other and who is changing it; someone who cannot read it learns nothing. */
@SpringBootTest(classes = BaobabServerApplication.class)
@AutoConfigureMockMvc
@ActiveProfiles("test")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class PresenceIntegrationTest {
    private static final String ADMIN = BaobabSecurityService.ADMIN_EMAIL;
    private static final String DEVELOPER = BaobabSecurityService.DEVELOPER_EMAIL;

    @Autowired private MockMvc mvc;
    @MockitoSpyBean private RealtimePublisher publisher;

    @Test
    void peopleOnOneRecordSeeEachOtherAndWhoIsChangingIt() throws Exception {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        String role = JsonPath.read(as(post("/api/document/Role").contentType(MediaType.APPLICATION_JSON)
                .content("{\"role_name\": \"Presence " + suffix + "\"}"), ADMIN).andReturn().getResponse().getContentAsString(), "$.name");
        String path = "/api/presence/Role/" + role;

        as(here(path, false), ADMIN).andExpect(status().isOk()).andExpect(jsonPath("$.others.length()").value(0))
                .andExpect(jsonPath("$.heartbeat_seconds").value(20));
        as(here(path, true), DEVELOPER).andExpect(jsonPath("$.others[0].user").value(ADMIN))
                .andExpect(jsonPath("$.others[0].editing").value(false));
        // The admin is told, with the record only, and then sees the developer changing it.
        verify(publisher, timeout(3000)).publishToUser(eq(ADMIN), eq(BaobabPresence.DESTINATION),
                argThat(message -> message != null && role.equals(message.payload().get("name"))));
        as(here(path, false), ADMIN).andExpect(jsonPath("$.others[0].user").value(DEVELOPER))
                .andExpect(jsonPath("$.others[0].editing").value(true)).andExpect(jsonPath("$.others[0].name").exists());

        as(delete(path), DEVELOPER).andExpect(status().isNoContent());
        as(here(path, false), ADMIN).andExpect(jsonPath("$.others.length()").value(0));

        // A record someone may not read, or that does not exist, is missing for them.
        as(here("/api/presence/Role/missing-" + suffix, false), ADMIN).andExpect(status().isNotFound());
        String clerk = "presence-" + suffix + "@example.org";
        String clerkRole = JsonPath.read(as(post("/api/document/Role").contentType(MediaType.APPLICATION_JSON)
                .content("{\"role_name\": \"Presence clerk " + suffix + "\"}"), ADMIN).andReturn().getResponse().getContentAsString(), "$.id");
        as(post("/api/document/User").contentType(MediaType.APPLICATION_JSON).content("{\"email\": \"" + clerk
                + "\", \"first_name\": \"Clerk\", \"primary_role\": \"" + clerkRole + "\"}"), ADMIN).andExpect(status().isCreated());
        int refused = as(here(path, false), clerk).andReturn().getResponse().getStatus();
        org.assertj.core.api.Assertions.assertThat(refused).isIn(403, 404);
    }

    private static MockHttpServletRequestBuilder here(String path, boolean editing) {
        return put(path).contentType(MediaType.APPLICATION_JSON).content("{\"editing\": " + editing + "}");
    }

    private ResultActions as(MockHttpServletRequestBuilder request, String actor) throws Exception {
        return mvc.perform(request.header(BaobabConstants.HEADER_TENANT, "default").header(BaobabConstants.HEADER_ACTOR, actor));
    }
}
