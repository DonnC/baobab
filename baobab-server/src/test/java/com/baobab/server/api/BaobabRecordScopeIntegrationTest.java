package com.baobab.server.api;

import com.baobab.core.Baobab;
import com.baobab.core.persistence.FilterCriterion;
import com.baobab.core.persistence.SqlFilterOperator;
import com.baobab.core.security.BaobabRecordScope;
import com.baobab.core.security.BaobabSecurityService;
import com.baobab.server.BaobabServerApplication;
import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.util.List;
import java.util.UUID;

import static org.hamcrest.Matchers.everyItem;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.startsWith;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** An app's record scope limits lists, single records and saves to the records a user may work with. */
@SpringBootTest(classes = BaobabServerApplication.class)
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(BaobabRecordScopeIntegrationTest.NorthOnly.class)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class BaobabRecordScopeIntegrationTest {

    private static final String TENANT = "default";
    private static final String ADMIN = BaobabSecurityService.ADMIN_EMAIL;

    @Autowired private MockMvc mvc;

    /** Stands in for "only my branch": users who cannot delete tasks work on northern ones. */
    @TestConfiguration
    static class NorthOnly {
        @Bean
        BaobabRecordScope northOnly() {
            return documentType -> "Task".equals(documentType) && !Baobab.can("Task", "DELETE")
                    ? List.of(new FilterCriterion("subject", SqlFilterOperator.LIKE, "North%"))
                    : List.of();
        }
    }

    @Test
    void usersReachOnlyTheRecordsInTheirScope() throws Exception {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        String clerk = clerkWithTaskRights(suffix);
        String north = createTask("North audit " + suffix, ADMIN).andExpect(status().isCreated()).andReturn()
                .getResponse().getContentAsString();
        String south = createTask("South audit " + suffix, ADMIN).andExpect(status().isCreated()).andReturn()
                .getResponse().getContentAsString();
        String northName = JsonPath.read(north, "$.name");
        String southName = JsonPath.read(south, "$.name");

        as(get("/api/document/Task?limit=1000"), clerk)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[*].subject", everyItem(startsWith("North"))))
                .andExpect(jsonPath("$[*].name", hasItem(northName)))
                .andExpect(jsonPath("$[*].name", not(hasItem(southName))));
        as(get("/api/core/document/Task/options?limit=100"), clerk)
                .andExpect(jsonPath("$.items[*].id", not(hasItem(southName))));

        as(get("/api/document/Task/" + southName), clerk).andExpect(status().isNotFound());
        as(put("/api/document/Task/" + southName).contentType(MediaType.APPLICATION_JSON)
                .content("{\"subject\": \"North takeover\"}"), clerk).andExpect(status().isNotFound());
        as(delete("/api/document/Task/" + southName), ADMIN).andExpect(status().isNoContent());

        as(get("/api/document/Task/" + northName), clerk).andExpect(status().isOk());
        as(put("/api/document/Task/" + northName).contentType(MediaType.APPLICATION_JSON)
                .content("{\"subject\": \"South move\"}"), clerk).andExpect(status().isForbidden());
        createTask("South new " + suffix, clerk).andExpect(status().isForbidden());
        createTask("North new " + suffix, clerk).andExpect(status().isCreated());
    }

    private String clerkWithTaskRights(String suffix) throws Exception {
        String roleId = JsonPath.read(as(post("/api/document/Role").contentType(MediaType.APPLICATION_JSON)
                .content("{\"role_name\": \"North Clerk " + suffix + "\"}"), ADMIN)
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString(), "$.id");
        as(post("/api/document/RolePermission").contentType(MediaType.APPLICATION_JSON).content("{\"role\": \"" + roleId
                + "\", \"document_type\": \"Task\", \"has_read\": true, \"has_write\": true, \"has_create\": true}"), ADMIN)
                .andExpect(status().isCreated());
        String clerk = "north-" + suffix + "@example.org";
        as(post("/api/document/User").contentType(MediaType.APPLICATION_JSON).content(
                "{\"email\": \"" + clerk + "\", \"first_name\": \"North\", \"primary_role\": \"" + roleId + "\"}"), ADMIN)
                .andExpect(status().isCreated());
        return clerk;
    }

    private ResultActions createTask(String subject, String actor) throws Exception {
        return as(post("/api/document/Task").contentType(MediaType.APPLICATION_JSON)
                .content("{\"subject\": \"" + subject + "\"}"), actor);
    }

    private ResultActions as(MockHttpServletRequestBuilder request, String actor) throws Exception {
        return mvc.perform(request.header("X-Baobab-Tenant", TENANT).header("X-Baobab-Actor", actor));
    }
}
