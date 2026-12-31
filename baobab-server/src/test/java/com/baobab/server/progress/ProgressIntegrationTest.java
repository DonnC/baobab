package com.baobab.server.progress;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.atMost;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.baobab.core.Baobab;
import com.baobab.core.progress.BaobabProgress;
import com.baobab.core.realtime.RealtimePublisher;
import com.baobab.core.security.BaobabSecurityService;
import com.baobab.core.security.TenantContext;
import com.baobab.core.security.TenantExecution;
import com.baobab.core.utils.BaobabConstants;
import com.baobab.server.BaobabServerApplication;
import com.jayway.jsonpath.JsonPath;
import java.util.Set;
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

/** Progress is read back by the person it belongs to, sent to them live and thinned out, and hidden from others. */
@SpringBootTest(classes = BaobabServerApplication.class)
@AutoConfigureMockMvc
@ActiveProfiles("test")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class ProgressIntegrationTest {
    private static final String ADMIN = BaobabSecurityService.ADMIN_EMAIL;

    @Autowired private MockMvc mvc;
    @MockitoSpyBean private RealtimePublisher publisher;

    @Test
    void theOwnerFollowsTheirWorkAndOthersCannotSeeIt() throws Exception {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        String clerk = "progress-" + suffix + "@example.org";
        String role = JsonPath.read(as(post("/api/document/Role").contentType(MediaType.APPLICATION_JSON)
                .content("{\"role_name\": \"Progress " + suffix + "\"}"), ADMIN).andReturn().getResponse().getContentAsString(), "$.id");
        as(post("/api/document/User").contentType(MediaType.APPLICATION_JSON).content("{\"email\": \"" + clerk
                + "\", \"first_name\": \"Clerk\", \"primary_role\": \"" + role + "\"}"), ADMIN).andExpect(status().isCreated());

        String key = "import:" + suffix;
        TenantContext.runAs(new TenantExecution("default", clerk, Set.of(), false), () -> {
            BaobabProgress progress = Baobab.progress(key).start(1_000, "Checking rows");
            for (int i = 0; i < 1_000; i++) progress.add(1);
            progress.say("Saving");
        });

        as(get("/api/progress/" + key), clerk).andExpect(status().isOk())
                .andExpect(jsonPath("$.state").value("RUNNING")).andExpect(jsonPath("$.done").value(1000))
                .andExpect(jsonPath("$.percent").value(100)).andExpect(jsonPath("$.message").value("Saving"));
        as(get("/api/progress/" + key), ADMIN).andExpect(status().isOk());
        as(get("/api/progress/unknown-" + suffix), clerk).andExpect(status().isNotFound());

        String theirs = "report:" + suffix;
        TenantContext.runAs(new TenantExecution("default", ADMIN, Set.of(BaobabSecurityService.ROLE_SYSTEM_MANAGER), false),
                () -> Baobab.progress(theirs).start(-1, "Counting").fail("The file could not be read."));
        as(get("/api/progress/" + theirs), clerk).andExpect(status().isNotFound());
        as(get("/api/progress/" + theirs), ADMIN).andExpect(jsonPath("$.state").value("FAILED")).andExpect(jsonPath("$.percent").value(-1));

        verify(publisher, atLeastOnce()).publishToUser(eq(clerk), eq(BaobabProgress.DESTINATION),
                argThat(message -> message != null && key.equals(message.payload().get("key"))));
        // A thousand adds over a hundred percents: about one message per percent, not one per add.
        verify(publisher, atMost(110)).publishToUser(eq(clerk), eq(BaobabProgress.DESTINATION), any());
    }

    private ResultActions as(MockHttpServletRequestBuilder request, String actor) throws Exception {
        return mvc.perform(request.header(BaobabConstants.HEADER_TENANT, "default").header(BaobabConstants.HEADER_ACTOR, actor));
    }
}
