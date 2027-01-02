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
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.AbstractMockHttpServletRequestBuilder;

import java.util.List;
import java.util.UUID;

import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.hamcrest.Matchers.everyItem;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.startsWith;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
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

        /** Stands in for "sent by or to my branch": projects the clerk owns, or that are named Open and Active. */
        @Bean
        BaobabRecordScope mineOrOpen() {
            return documentType -> "Project".equals(documentType) && !Baobab.can("Project", "DELETE")
                    ? List.of(FilterCriterion.anyOf(
                            List.of(new FilterCriterion("owner", SqlFilterOperator.EQ, Baobab.user().getUserEmail())),
                            List.of(new FilterCriterion("project_name", SqlFilterOperator.LIKE, "Open%"),
                                    new FilterCriterion("status", SqlFilterOperator.EQ, "Active"))))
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
        String northId = JsonPath.read(north, "$.id");
        String southId = JsonPath.read(south, "$.id");
        as(get("/api/core/document/Task/titles").param("ids", northId + "," + southId + ",not-an-id"), clerk)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$['" + northId + "']").value("North audit " + suffix))
                .andExpect(jsonPath("$['" + southId + "']").doesNotExist())
                .andExpect(jsonPath("$['not-an-id']").doesNotExist());
        as(get("/api/core/document"), clerk)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[?(@.resource_name == 'Task')].module").exists())
                .andExpect(jsonPath("$[0].fields").doesNotExist());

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

    @Test
    void aScopeMayLetSeveralGroupsSeeARecord() throws Exception {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        String clerk = clerkWithTaskRights(suffix);
        createProject("Mine " + suffix, "Draft", clerk).andExpect(status().isCreated());
        String open = JsonPath.read(createProject("Open " + suffix, "Active", ADMIN).andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString(), "$.id");
        String draft = JsonPath.read(createProject("Open draft " + suffix, "Draft", ADMIN).andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString(), "$.id");
        createProject("Closed " + suffix, "Active", ADMIN).andExpect(status().isCreated());

        // Every condition of one group must hold, and the caller's own filters apply on top of all groups.
        String named = "[[\"project_name\",\"like\",\"%" + suffix + "\"]]";
        as(get("/api/document/Project").param("filters", named), clerk).andExpect(status().isOk())
                .andExpect(header().string("X-Total-Count", "2"))
                .andExpect(jsonPath("$[*].project_name", containsInAnyOrder("Mine " + suffix, "Open " + suffix)));
        as(get("/api/document/Project").param("filters", named.replace("]]", "],[\"status\",\"=\",\"Draft\"]]")), clerk)
                .andExpect(jsonPath("$[*].project_name", contains("Mine " + suffix)));
        as(get("/api/core/document/Project/options").param("q", suffix), clerk).andExpect(status().isOk())
                .andExpect(jsonPath("$.items[*].id", not(hasItem(draft))));
        // Two letters search the newest records only (too short for the search indexes), with the same limits.
        as(get("/api/core/document/Project/options").param("q", "Op"), clerk).andExpect(status().isOk())
                .andExpect(jsonPath("$.items[*].id", hasItem("Open " + suffix)))
                .andExpect(jsonPath("$.items[*].id", not(hasItem("Open draft " + suffix))));
        as(post("/api/system/apps/home/data").contentType(MediaType.APPLICATION_JSON).content(
                "{\"blocks\": [{\"fieldname\": \"all\", \"type\": \"Shortcut\", \"settings\": {\"document\": \"Project\", \"filters\": " + named + "}}]}"), clerk)
                .andExpect(status().isOk()).andExpect(jsonPath("$.all.value").value(2));

        as(get("/api/document/Project/" + open), clerk).andExpect(status().isOk());
        as(get("/api/document/Project/" + draft), clerk).andExpect(status().isNotFound());
        update(draft, "Active", clerk).andExpect(status().isNotFound());
        // Leaving one group without entering another is refused; records that are the clerk's own may change freely.
        update(open, "Done", clerk).andExpect(status().isForbidden());
        update("Mine " + suffix, "Done", clerk).andExpect(status().isOk());

        as(get("/api/document/Version").param("filters", "[[\"ref_type\",\"=\",\"Project\"],[\"ref_id\",\"=\",\"" + draft + "\"]]"), clerk)
                .andExpect(status().isOk()).andExpect(header().string("X-Total-Count", "0"));
        upload("Project", "documentId", open, clerk).andExpect(status().isCreated());
        upload("Project", "documentId", draft, clerk).andExpect(status().isNotFound());
    }

    private ResultActions createProject(String name, String status, String actor) throws Exception {
        return as(post("/api/document/Project").contentType(MediaType.APPLICATION_JSON).content("{\"project_name\": \"" + name
                + "\", \"status\": \"" + status + "\", \"start_date\": \"2026-12-01\"}"), actor);
    }

    private ResultActions update(String project, String status, String actor) throws Exception {
        return as(put("/api/document/Project/" + project).contentType(MediaType.APPLICATION_JSON)
                .content("{\"status\": \"" + status + "\"}"), actor);
    }

    @Test
    void changeHistoryFollowsTheRecordItDescribes() throws Exception {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        String clerk = clerkWithTaskRights(suffix);
        String north = editedTask("North history " + suffix);
        String south = editedTask("South history " + suffix);
        String northVersion = versionOf(north);
        String southVersion = versionOf(south);

        // One record's history needs access to that record.
        as(get("/api/document/Version").param("filters", historyOf(north)), clerk)
                .andExpect(status().isOk()).andExpect(jsonPath("$[0].name").value(northVersion));
        as(get("/api/document/Version").param("filters", historyOf(south)), clerk)
                .andExpect(status().isOk()).andExpect(jsonPath("$").isEmpty()).andExpect(header().string("X-Total-Count", "0"));
        as(get("/api/document/Version/" + northVersion), clerk).andExpect(status().isOk());
        as(get("/api/document/Version/" + southVersion), clerk).andExpect(status().isNotFound());

        // Lists across records leave out types the clerk sees only part of, and types they cannot read.
        as(get("/api/document/Version?limit=1000"), clerk).andExpect(status().isOk())
                .andExpect(jsonPath("$[*].ref_type", not(hasItem("Task")))).andExpect(jsonPath("$[*].ref_type", not(hasItem("Role"))));
        as(get("/api/document/Version?limit=1000&fields=name,ref_id"), clerk).andExpect(status().isOk())
                .andExpect(jsonPath("$[*].name", not(hasItem(southVersion))));
        as(get("/api/core/document/Version/options?limit=100"), clerk).andExpect(status().isOk())
                .andExpect(jsonPath("$.items[*].id", not(hasItem(southVersion))));

        as(get("/api/document/Version?limit=1000"), ADMIN).andExpect(status().isOk())
                .andExpect(jsonPath("$[*].name", hasItem(southVersion)));
    }

    @Test
    void filesAttachOnlyToRecordsTheUserMayChange() throws Exception {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        String clerk = clerkWithTaskRights(suffix);
        String north = JsonPath.read(createTask("North files " + suffix, ADMIN).andReturn().getResponse().getContentAsString(), "$.id");
        String south = JsonPath.read(createTask("South files " + suffix, ADMIN).andReturn().getResponse().getContentAsString(), "$.id");

        upload("Task", "documentId", north, clerk).andExpect(status().isCreated());
        upload("Task", "documentId", south, clerk).andExpect(status().isNotFound());
        upload("Task", "attachmentDraftId", south, clerk).andExpect(status().isNotFound());
        upload("Task", "documentId", UUID.randomUUID().toString(), clerk).andExpect(status().isNotFound());
        upload("Task", "attachmentDraftId", UUID.randomUUID().toString(), clerk).andExpect(status().isCreated());

        // Someone who may create comments but not edit them attaches to their own only.
        String own = comment(north, clerk);
        String other = comment(north, ADMIN);
        upload("Comment", "documentId", own, clerk).andExpect(status().isCreated());
        upload("Comment", "documentId", other, clerk).andExpect(status().isForbidden());
    }

    @Test
    void aDraftsFileIsReadableByItsUploaderUntilTheRecordIsSaved() throws Exception {
        String clerk = clerkWithTaskRights(UUID.randomUUID().toString().substring(0, 8));
        for (String draft : List.of("new-task", UUID.randomUUID().toString())) {
            String content = "/api/core/files/" + JsonPath.read(upload("Task", "attachmentDraftId", draft, clerk)
                    .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString(), "$.fileId") + "/content";
            as(get(content), clerk).andExpect(status().isOk());
            as(get(content), ADMIN).andExpect(status().isNotFound());
        }
    }

    private String comment(String task, String actor) throws Exception {
        return JsonPath.read(as(post("/api/document/Comment").contentType(MediaType.APPLICATION_JSON).content(
                "{\"comment_type\": \"Comment\", \"reference_type\": \"Task\", \"reference_id\": \"" + task + "\", \"comment_by\": \"" + actor + "\", \"content\": \"Noted\"}"), actor)
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString(), "$.id");
    }

    private ResultActions upload(String type, String targetField, String target, String actor) throws Exception {
        return as(multipart("/api/core/files/upload").file("file", "note".getBytes())
                .param("documentType", type).param(targetField, target), actor);
    }

    /** The id of a new task that was changed once, so it has a Version. */
    private String editedTask(String subject) throws Exception {
        String task = createTask(subject, ADMIN).andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        as(put("/api/document/Task/" + JsonPath.read(task, "$.name")).contentType(MediaType.APPLICATION_JSON)
                .content("{\"subject\": \"" + subject + " edited\"}"), ADMIN).andExpect(status().isOk());
        return JsonPath.read(task, "$.id");
    }

    private String versionOf(String task) throws Exception {
        return JsonPath.read(as(get("/api/document/Version").param("filters", historyOf(task)), ADMIN)
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString(), "$[0].name");
    }

    private static String historyOf(String task) {
        return "[[\"ref_type\",\"=\",\"Task\"],[\"ref_id\",\"=\",\"" + task + "\"]]";
    }

    private void grant(String roleId, String documentType, String rights) throws Exception {
        as(post("/api/document/RolePermission").contentType(MediaType.APPLICATION_JSON).content("{\"role\": \"" + roleId
                + "\", \"document_type\": \"" + documentType + "\", " + rights + "}"), ADMIN).andExpect(status().isCreated());
    }

    private String clerkWithTaskRights(String suffix) throws Exception {
        String roleId = JsonPath.read(as(post("/api/document/Role").contentType(MediaType.APPLICATION_JSON)
                .content("{\"role_name\": \"North Clerk " + suffix + "\"}"), ADMIN)
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString(), "$.id");
        grant(roleId, "Task", "\"has_read\": true, \"has_write\": true, \"has_create\": true");
        grant(roleId, "Project", "\"has_read\": true, \"has_write\": true, \"has_create\": true");
        grant(roleId, "Version", "\"has_read\": true");
        grant(roleId, "Comment", "\"has_read\": true, \"has_create\": true");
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

    private ResultActions as(AbstractMockHttpServletRequestBuilder<?> request, String actor) throws Exception {
        return mvc.perform(request.header("X-Baobab-Tenant", TENANT).header("X-Baobab-Actor", actor));
    }
}
