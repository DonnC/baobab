package com.baobab.server.sharing;

import com.baobab.core.Baobab;
import com.baobab.core.persistence.BaobabDB;
import com.baobab.core.persistence.FilterCriterion;
import com.baobab.core.persistence.SqlFilterOperator;
import com.baobab.core.exception.BaobabPermissionDeniedException;
import com.baobab.core.security.BaobabRecordAccess;
import com.baobab.core.security.BaobabRecordScope;
import com.baobab.core.security.RecordGrant;
import com.baobab.core.security.BaobabSecurityService;
import com.baobab.core.security.TenantContext;
import com.baobab.core.security.TenantExecution;
import com.baobab.server.BaobabServerApplication;
import com.baobab.server.files.UploadCleanup;
import com.jayway.jsonpath.JsonPath;
import java.sql.Timestamp;
import java.time.LocalDateTime;
import org.hamcrest.Matchers;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.AbstractMockHttpServletRequestBuilder;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** One record given to one user or role: what it opens, what it never opens, and how it ends. */
@SpringBootTest(classes = BaobabServerApplication.class)
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(RecordSharingIntegrationTest.Scopes.class)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class RecordSharingIntegrationTest {
    private static final String ADMIN = BaobabSecurityService.ADMIN_EMAIL;
    private static final String ENDED = "Ended";

    @Autowired protected MockMvc mvc;
    @Autowired protected JdbcTemplate jdbc;
    @Autowired protected BaobabDB db;
    @Autowired UploadCleanup cleanup;

    private String suffix;

    /** Clerks work on tasks named Mine (sharing may add others) and nobody but an administrator sees Sealed ones. */
    @TestConfiguration
    static class Scopes {
        @Bean
        BaobabRecordScope ownWork() {
            return new BaobabRecordScope() {
                @Override public List<FilterCriterion> conditions(String type) {
                    return "Task".equals(type) && user().startsWith("clerk")
                            ? List.of(new FilterCriterion("subject", SqlFilterOperator.LIKE, "Mine%")) : List.of();
                }
                @Override public boolean shareable(String type) { return true; }
            };
        }

        @Bean
        BaobabRecordScope sealed() {
            return type -> "Task".equals(type) && !ADMIN.equals(user())
                    ? List.of(new FilterCriterion("subject", SqlFilterOperator.NE, "Sealed")) : List.of();
        }

        private static String user() {
            return TenantContext.current().map(TenantExecution::userId).orElse("");
        }
    }

    @BeforeEach
    void names() {
        suffix = UUID.randomUUID().toString().substring(0, 8);
    }

    @Test
    void someoneWithoutTheRoleReachesOnlyTheSharedRecord() throws Exception {
        String guest = user("guest", role("Guest"));
        Task shared = task("Shared"), other = task("Other");
        as(get("/api/document/Task"), guest).andExpect(status().isForbidden());
        as(get("/api/core/document/Task/schema"), guest).andExpect(status().isForbidden());
        as(get("/api/core/document/SubTaskItem/schema"), guest).andExpect(status().isForbidden());

        share(shared, "User", guest, "Read", null, ADMIN).andExpect(status().isOk());

        as(get("/api/document/Task?limit=1000"), guest).andExpect(status().isOk())
                .andExpect(jsonPath("$[*].name", contains(shared.name))).andExpect(header().string("X-Total-Count", "1"));
        as(get("/api/document/Task?limit=1000&fields=name,subject"), guest).andExpect(jsonPath("$[*].name", contains(shared.name)));
        as(get("/api/document/Task").param("filters", "[[\"name\",\"=\",\"" + other.name + "\"]]"), guest)
                .andExpect(jsonPath("$").isEmpty()).andExpect(header().string("X-Total-Count", "0"));
        as(get("/api/core/document/Task/options?limit=100"), guest).andExpect(jsonPath("$.items[*].id", contains(shared.name)));
        as(get("/api/core/document/Task/schema"), guest).andExpect(status().isOk());
        // The form needs the layout of its tables; their records stay closed.
        as(get("/api/core/document/SubTaskItem/schema"), guest).andExpect(status().isOk());
        as(get("/api/document/SubTaskItem"), guest).andExpect(status().isForbidden());
        as(get("/api/core/document/Project/schema"), guest).andExpect(status().isForbidden());
        as(get("/api/document/Task/" + shared.name), guest).andExpect(status().isOk());
        as(get("/api/document/Task/" + shared.id), guest).andExpect(status().isOk());
        as(get("/api/document/Task/" + other.name), guest).andExpect(status().isNotFound());

        // Reading is all a Read share gives.
        save(shared, "Changed", guest).andExpect(status().isForbidden());
        as(delete("/api/document/Task/" + shared.name), guest).andExpect(status().isForbidden());
        as(post("/api/document/Task").contentType(MediaType.APPLICATION_JSON).content("{\"subject\": \"New\"}"), guest).andExpect(status().isForbidden());
        as(get("/api/shares/Task/" + shared.name), guest).andExpect(status().isForbidden());
        as(get("/api/shares/Task/" + shared.name + "/access"), guest).andExpect(jsonPath("$.read").value(true))
                .andExpect(jsonPath("$.write").value(false)).andExpect(jsonPath("$.share").value(false)).andExpect(jsonPath("$.direct").value(false));
        as(get("/api/shares"), guest).andExpect(jsonPath("$[*].name", contains(shared.name)))
                .andExpect(jsonPath("$[0].title").value("Shared " + suffix));
        // Documents it links to stay closed.
        as(get("/api/document/Project"), guest).andExpect(status().isForbidden());
    }

    @Test
    void anEditShareAllowsChangingThatRecordAndNothingElse() throws Exception {
        String guest = user("guest", role("Guest"));
        Task shared = task("Shared"), other = task("Other");
        share(shared, "User", guest, "Edit", null, ADMIN).andExpect(status().isOk());

        save(shared, "Changed by guest", guest).andExpect(status().isOk()).andExpect(jsonPath("$.subject").value("Changed by guest"));
        save(other, "Changed by guest", guest).andExpect(status().isNotFound());
        as(delete("/api/document/Task/" + shared.name), guest).andExpect(status().isForbidden());
        // Attaching a file changes the record, so an Edit share allows it there only.
        String attached = JsonPath.read(upload(guest, "documentId", shared.id).andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString(), "$.fileId");
        as(get("/api/core/files/" + attached + "/content"), guest).andExpect(status().isOk());
        upload(guest, "documentId", other.id).andExpect(status().isNotFound());
        upload(guest, "attachmentDraftId", other.id).andExpect(status().isNotFound());
        upload(guest, "attachmentDraftId", UUID.randomUUID().toString()).andExpect(status().isForbidden());
        // A stale copy is still refused.
        as(put("/api/document/Task/" + shared.name).contentType(MediaType.APPLICATION_JSON).content("{\"subject\": \"Old\", \"version\": 0}"), guest)
                .andExpect(status().isConflict());

        // Changing the share to Read ends editing, and there is still one share.
        share(shared, "User", guest, "Read", null, ADMIN).andExpect(status().isOk());
        save(shared, "Again", guest).andExpect(status().isForbidden());
        upload(guest, "documentId", shared.id).andExpect(status().isForbidden());
        as(get("/api/shares/Task/" + shared.name), ADMIN).andExpect(jsonPath("$", hasSize(1))).andExpect(jsonPath("$[0].access").value("Read"));
    }

    @Test
    void sharesReachPastAWorkScopeButNotPastABoundary() throws Exception {
        String clerk = user("clerk", role("Clerk", "Task", "\"has_read\": true, \"has_write\": true, \"has_delete\": true"));
        Task mine = task("Mine"), theirs = task("Theirs"), hidden = task("Hidden"), sealed = task("Sealed", "Sealed");
        share(theirs, "User", clerk, "Read", null, ADMIN).andExpect(status().isOk());
        share(sealed, "User", clerk, "Edit", null, ADMIN).andExpect(status().isOk());

        as(get("/api/document/Task?limit=1000"), clerk).andExpect(status().isOk())
                .andExpect(jsonPath("$[*].name", hasItem(mine.name))).andExpect(jsonPath("$[*].name", hasItem(theirs.name)))
                .andExpect(jsonPath("$[*].name", not(hasItem(hidden.name)))).andExpect(jsonPath("$[*].name", not(hasItem(sealed.name))));
        as(get("/api/document/Task/" + sealed.name), clerk).andExpect(status().isNotFound());
        as(get("/api/shares"), clerk).andExpect(jsonPath("$[*].name", contains(theirs.name)));

        // The role's own rights do not extend to a record only shared to read.
        save(theirs, "Mine now", clerk).andExpect(status().isForbidden());
        as(delete("/api/document/Task/" + theirs.name), clerk).andExpect(status().isForbidden());
        as(multipart("/api/core/files/upload").file("file", "x".getBytes()).param("documentType", "Task").param("documentId", theirs.id), clerk)
                .andExpect(status().isForbidden());
        share(theirs, "User", clerk, "Edit", null, ADMIN).andExpect(status().isOk());
        save(theirs, "Still theirs", clerk).andExpect(status().isOk());
        upload(clerk, "documentId", theirs.id).andExpect(status().isCreated());
        save(mine, "Moved away", clerk).andExpect(status().isForbidden());

        // Work Baobab routes to someone (a workflow approver in another branch) is theirs to open, past the boundary.
        jdbc.update("UPDATE " + db.table("RecordShare") + " SET shared_by = ? WHERE ref_id = ?", "baobab", sealed.id);
        as(get("/api/document/Task/" + sealed.name), clerk).andExpect(status().isOk());
        as(get("/api/document/Task?limit=1000"), clerk).andExpect(jsonPath("$[*].name", hasItem(sealed.name)));
    }

    @Test
    void roleSharesFollowMembershipAndSharesEnd() throws Exception {
        String team = role("Team");
        String member = user("member", team), outsider = user("outsider", role("Outside"));
        Task shared = task("Shared"), temporary = task("Temporary");
        share(shared, "Role", team, "Read", null, ADMIN).andExpect(status().isOk());
        as(get("/api/document/Task/" + shared.name), member).andExpect(status().isOk());
        as(get("/api/document/Task/" + shared.name), outsider).andExpect(status().isForbidden());

        share(temporary, "User", outsider, "Edit", Instant.now().plus(1, ChronoUnit.HOURS), ADMIN).andExpect(status().isOk());
        as(get("/api/document/Task/" + temporary.name), outsider).andExpect(status().isOk());
        jdbc.update("UPDATE " + db.table("RecordShare") + " SET expires_at = ? WHERE ref_id = ?",
                Timestamp.from(Instant.now().minus(1, ChronoUnit.MINUTES)), temporary.id);
        as(get("/api/document/Task/" + temporary.name), outsider).andExpect(status().isForbidden());
        save(temporary, ENDED, outsider).andExpect(status().isForbidden());

        String id = JsonPath.read(as(get("/api/shares/Task/" + shared.name), ADMIN).andReturn().getResponse().getContentAsString(), "$[0].id");
        as(delete("/api/shares/Task/" + temporary.name + "/" + id), ADMIN).andExpect(status().isNotFound());
        as(delete("/api/shares/Task/" + shared.name + "/" + id), ADMIN).andExpect(status().isNoContent());
        as(get("/api/document/Task/" + shared.name), member).andExpect(status().isForbidden());
    }

    @Test
    void sharingNeedsTheActionAndNeverGivesMoreThanTheSharerHas() throws Exception {
        String guest = user("guest", role("Guest"));
        String plain = user("plain", role("Plain", "Task", "\"has_read\": true, \"has_write\": true"));
        String reader = user("reader", role("Reader", "Task", "\"has_read\": true, \"actions\": \"share\""));
        String clerk = user("clerk", role("Clerk", "Task", "\"has_read\": true, \"has_write\": true, \"actions\": \"share\""));
        Task record = task("Record");

        share(record, "User", guest, "Read", null, plain).andExpect(status().isForbidden());
        share(record, "User", guest, "Edit", null, reader).andExpect(status().isForbidden());
        share(record, "User", guest, "Read", null, reader).andExpect(status().isOk());
        as(get("/api/shares/Task/" + record.name + "/recipients").param("q", "guest-" + suffix), reader)
                .andExpect(jsonPath("$[*].description", contains(guest)));
        as(get("/api/shares/Task/" + record.name + "/recipients"), plain).andExpect(status().isForbidden());

        // What reached the clerk through a share is not theirs to pass on.
        share(record, "User", clerk, "Edit", null, ADMIN).andExpect(status().isOk());
        save(record, "By clerk", clerk).andExpect(status().isOk());
        share(record, "User", guest, "Edit", null, clerk).andExpect(status().isForbidden());

        share(record, "User", reader, "Read", null, reader).andExpect(status().isBadRequest());
        share(record, "User", "nobody@example.org", "Read", null, ADMIN).andExpect(status().isBadRequest());
        share(record, "User", guest, "Own", null, ADMIN).andExpect(status().isBadRequest());
        share(record, "User", guest, "Read", Instant.now().minusSeconds(60), ADMIN).andExpect(status().isBadRequest());
        as(post("/api/shares/Role/System Manager").contentType(MediaType.APPLICATION_JSON)
                .content("{\"recipientType\": \"User\", \"recipient\": \"" + guest + "\", \"access\": \"Read\"}"), ADMIN).andExpect(status().is4xxClientError());
        // Shares are written by the commands only.
        as(post("/api/document/RecordShare").contentType(MediaType.APPLICATION_JSON).content("{\"ref_type\": \"Task\"}"), ADMIN).andExpect(status().isForbidden());
        as(get("/api/core/document/actions"), ADMIN).andExpect(jsonPath("$.Task", hasItem("share"))).andExpect(jsonPath("$.Role", not(hasItem("share")))).andExpect(jsonPath("$.Role", hasItem("export")));
    }

    @Test
    void historyCommentsAndFilesFollowTheSharedRecord() throws Exception {
        String rights = "\"has_read\": true, \"has_create\": true";
        String role = role("Guest", "Comment", rights);
        grant(role, "Version", "\"has_read\": true");
        String guest = user("guest", role);
        Task shared = task("Shared"), other = task("Other");
        save(shared, "Shared twice", ADMIN).andExpect(status().isOk());
        String sharedComment = comment(shared, ADMIN).andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        String otherComment = comment(other, ADMIN).andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        String file = file("Task", shared.id), otherFile = file("Task", other.id);
        String commentFile = file("Comment", JsonPath.read(otherComment, "$.id"));
        share(shared, "User", guest, "Read", null, ADMIN).andExpect(status().isOk());

        as(get("/api/document/Comment?reference_type=Task&reference_id=" + shared.id), guest).andExpect(jsonPath("$", hasSize(1)));
        as(get("/api/document/Comment?reference_type=Task&reference_id=" + other.id), guest).andExpect(jsonPath("$").isEmpty());
        as(get("/api/document/Comment?limit=1000"), guest).andExpect(status().isOk())
                .andExpect(jsonPath("$[*].name", not(hasItem(JsonPath.<String>read(otherComment, "$.name")))));
        as(get("/api/document/Comment/" + JsonPath.read(sharedComment, "$.name")), guest).andExpect(status().isOk());
        as(get("/api/document/Comment/" + JsonPath.read(otherComment, "$.name")), guest).andExpect(status().isNotFound());
        comment(shared, guest).andExpect(status().isCreated());
        comment(other, guest).andExpect(status().isForbidden());
        as(get("/api/audit/document/Task/" + shared.name + "/versions"), guest).andExpect(status().isOk()).andExpect(jsonPath("$", hasSize(1)));
        as(get("/api/audit/document/Task/" + other.name + "/versions"), guest).andExpect(status().isNotFound());

        as(get("/api/core/files/" + file + "/content"), guest).andExpect(status().isOk());
        as(get("/api/core/files/" + otherFile + "/content"), guest).andExpect(status().isNotFound());
        as(get("/api/core/files/" + commentFile + "/content"), guest).andExpect(status().isNotFound());
        as(get("/api/core/files/" + commentFile + "/content"), ADMIN).andExpect(status().isOk());
    }

    @Test
    void oneFileIsSharedToReadWithoutItsRecord() throws Exception {
        String guest = user("filer", role("Filer", "Task", "\"has_read\": false"));
        Task secret = task("Secret");
        String file = file("Task", secret.id);
        as(get("/api/core/files/" + file + "/content"), guest).andExpect(status().isNotFound());
        as(post("/api/shares/File/" + file).contentType(MediaType.APPLICATION_JSON)
                .content("{\"recipientType\": \"User\", \"recipient\": \"" + guest + "\"}"), guest).andExpect(status().isNotFound());

        // Someone who reads the file's record shares that one file, to read only.
        as(get("/api/shares/File/" + file + "/access"), ADMIN).andExpect(jsonPath("$.share").value(true)).andExpect(jsonPath("$.write").value(false));
        as(post("/api/shares/File/" + file).contentType(MediaType.APPLICATION_JSON)
                .content("{\"recipientType\": \"User\", \"recipient\": \"" + guest + "\", \"access\": \"Edit\"}"), ADMIN)
                .andExpect(status().isBadRequest());
        as(post("/api/shares/File/" + file).contentType(MediaType.APPLICATION_JSON)
                .content("{\"recipientType\": \"User\", \"recipient\": \"" + guest + "\"}"), ADMIN).andExpect(status().isOk());

        as(get("/api/core/files/" + file + "/content"), guest).andExpect(status().isOk());
        as(get("/api/document/Task/" + secret.name), guest).andExpect(status().isForbidden());
        as(get("/api/shares"), guest).andExpect(jsonPath("$[*].name", hasItem(file)));
        // The person it was shared with cannot pass it on.
        as(get("/api/shares/File/" + file + "/access"), guest).andExpect(jsonPath("$.share").value(false));
    }

    @Test
    void appCodeSeesTheSameRecordsAndSharesGoWithTheirRecordOrRecipient() throws Exception {
        String guest = user("guest", role("Guest")), leaver = user("leaver", role("Leaver"));
        Task shared = task("Shared"), other = task("Other");
        share(shared, "User", guest, "Read", null, ADMIN).andExpect(status().isOk());
        share(shared, "User", leaver, "Read", null, ADMIN).andExpect(status().isOk());
        share(other, "User", leaver, "Read", null, ADMIN).andExpect(status().isOk());
        TenantContext.callAs(new TenantExecution("default", guest, Set.of(), false), () -> {
            assertThat(Baobab.get("Task", shared.name)).isPresent();
            assertThat(Baobab.get("Task", other.name)).isEmpty();
            assertThat(Baobab.list("Task", Map.of(), 100)).extracting(record -> record.getName()).containsExactly(shared.name);
            return null;
        });
        // Another workspace sees nothing of it.
        mvc.perform(get("/api/document/Task/" + shared.name).header("X-Baobab-Tenant", "tenant-alpha").header("X-Baobab-Actor", guest))
                .andExpect(status().is4xxClientError());

        assertThat(shareNotices(guest)).containsExactly(ADMIN + " shared " + shared.name + " with you");
        as(delete("/api/document/User/" + leaver), ADMIN).andExpect(status().isNoContent());
        assertThat(shares(other)).isZero();
        assertThat(shares(shared)).isEqualTo(1);
        as(delete("/api/document/Task/" + shared.name), ADMIN).andExpect(status().isNoContent());
        assertThat(shares(shared)).isZero();
    }

    @Test
    void appCodeSharesAsTheUserOrAsTheAppItself() throws Exception {
        String guest = user("guest", role("Guest")), plain = user("plain", role("Plain", "Task", "\"has_read\": true"));
        Task task = task("Shared");
        TenantContext.callAs(new TenantExecution("default", plain, Set.of(), false), () -> {
            var record = Baobab.get("Task", task.name).orElseThrow();
            assertThatThrownBy(() -> Baobab.sharing().share(record, RecordGrant.user(guest))).isInstanceOf(BaobabPermissionDeniedException.class);
            // The app may decide to share, whoever is signed in.
            Baobab.asSystem(() -> Baobab.sharing().share(record, RecordGrant.user(guest).edit().because("Reviewer")));
            return null;
        });
        as(get("/api/document/Task/" + task.name), guest).andExpect(status().isOk());
        TenantContext.callAs(new TenantExecution("default", guest, Set.of(), false), () -> {
            var record = Baobab.get("Task", task.name).orElseThrow();
            assertThat(Baobab.can(record, "WRITE")).isTrue();
            assertThat(Baobab.can(record, "DELETE")).isFalse();
            assertThat(Baobab.can(record, BaobabRecordAccess.DIRECT)).isFalse();
            assertThat(Baobab.asSystem(() -> Baobab.sharing().shares(record))).hasSize(1);
            assertThat(Baobab.sharing().sharedWithMe(20, 0)).extracting(shared -> shared.name()).containsExactly(task.name);
            assertThat(Baobab.asSystem(() -> Baobab.sharing().recipients(record, plain, 20))).extracting(found -> found.description()).containsExactly(plain);
            assertThat(Baobab.asSystem(() -> Baobab.sharing().stopSharingWithRole(record, guest))).isFalse();
            assertThat(Baobab.asSystem(() -> Baobab.sharing().stopSharingWithUser(record, guest))).isTrue();
            return null;
        });
        as(get("/api/document/Task/" + task.name), guest).andExpect(status().isForbidden());
    }

    @Test
    void creatingNeverOverwritesFilesNeverMoveAndCommentsKeepTheirAuthor() throws Exception {
        String maker = user("maker", role("Maker", "Task", "\"has_read\": true, \"has_create\": true"));
        grant(roleOf(maker), "Comment", "\"has_read\": true, \"has_create\": true, \"has_write\": true, \"has_delete\": true");
        Task victim = task("Victim");
        // Create with someone else's id or name adds nothing and changes nothing.
        as(post("/api/document/Task").contentType(MediaType.APPLICATION_JSON)
                .content("{\"id\": \"" + victim.id + "\", \"subject\": \"Taken\"}"), maker).andExpect(status().isCreated());
        as(post("/api/document/Task").contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\": \"" + victim.name + "\", \"subject\": \"Taken\"}"), maker).andExpect(status().isConflict());
        as(get("/api/document/Task/" + victim.name), ADMIN).andExpect(jsonPath("$.subject").value("Victim " + suffix))
                .andExpect(jsonPath("$.owner").value(ADMIN));

        // Naming another record's id as an upload draft moves none of its files.
        String editor = user("editor", role("Editor"));
        Task shared = task("Open"), secret = task("Secret");
        String file = file("Task", secret.id);
        share(shared, "User", editor, "Edit", null, ADMIN).andExpect(status().isOk());
        as(put("/api/document/Task/" + shared.name).contentType(MediaType.APPLICATION_JSON)
                .content("{\"__baobab_attachment_draft_id\": \"" + secret.id + "\"}"), editor).andExpect(status().isOk());
        as(get("/api/core/files/" + file + "/content"), editor).andExpect(status().isNotFound());

        // Comments carry the writer's own name; only they change or delete them.
        String mine = JsonPath.read(as(post("/api/document/Comment").contentType(MediaType.APPLICATION_JSON).content("{\"comment_type\": \"Comment\", \"reference_type\": \"Task\","
                + " \"reference_id\": \"" + victim.id + "\", \"comment_by\": \"" + ADMIN + "\", \"content\": \"Forged\"}"), maker)
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString(), "$.name");
        as(get("/api/document/Comment/" + mine), ADMIN).andExpect(jsonPath("$.comment_by").value(maker));
        String theirs = JsonPath.read(comment(victim, ADMIN).andExpect(status().isCreated()).andReturn().getResponse().getContentAsString(), "$.name");
        as(put("/api/document/Comment/" + theirs).contentType(MediaType.APPLICATION_JSON).content("{\"content\": \"APPROVED by me\"}"), maker)
                .andExpect(status().isForbidden());
        as(delete("/api/document/Comment/" + theirs), maker).andExpect(status().isForbidden());

        // Table rows are reached only through their record.
        as(get("/api/document/SubTaskItem"), maker).andExpect(status().isForbidden());
    }

    @Test
    void uploadedFilesThatABrowserCouldRunAreDownloadedNeverShown() throws Exception {
        Task task = task("Files");
        for (String[] kind : new String[][] {{"page.html", "text/html"}, {"x.svg", "image/svg+xml"}, {"x.js", "text/javascript"}, {"x.xml", "application/xml"}}) {
            String id = JsonPath.read(as(multipart("/api/core/files/upload").file(new MockMultipartFile("file", kind[0], kind[1],
                    "<script>alert(1)</script>".getBytes())).param("documentType", "Task").param("documentId", task.id), ADMIN)
                    .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString(), "$.fileId");
            as(get("/api/core/files/" + id + "/content"), ADMIN).andExpect(status().isOk())
                    .andExpect(header().string("Content-Disposition", Matchers.startsWith("attachment")))
                    .andExpect(header().string("Content-Security-Policy", Matchers.containsString("sandbox")))
                    .andExpect(header().string("X-Content-Type-Options", "nosniff"));
        }
        String image = JsonPath.read(as(multipart("/api/core/files/upload").file(new MockMultipartFile("file", "x.png", "image/png",
                new byte[] {(byte) 0x89, 'P', 'N', 'G'})).param("documentType", "Task").param("documentId", task.id), ADMIN)
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString(), "$.fileId");
        as(get("/api/core/files/" + image + "/content"), ADMIN)
                .andExpect(header().string("Content-Disposition", Matchers.startsWith("inline")));
    }

    @Test
    void whatPeopleSendInIsBounded() throws Exception {
        String worker = user("worker", role("Worker", "Task", "\"has_read\": true, \"has_create\": true, \"has_write\": true"));
        Task task = task("Bounded");
        // Signing in accepts only a small body.
        mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON).content("{\"username\": \"" + "x".repeat(70_000) + "\"}"))
                .andExpect(status().is(413));
        // So does any request without credentials, such as an app's guest form.
        mvc.perform(post("/api/anything/guest").contentType(MediaType.APPLICATION_JSON).content("{\"note\": \"" + "x".repeat(70_000) + "\"}"))
                .andExpect(status().is(413));
        // No single text value over a million characters.
        as(put("/api/document/Task/" + task.name).contentType(MediaType.APPLICATION_JSON)
                .content("{\"description\": \"" + "y".repeat(1_000_001) + "\"}"), ADMIN).andExpect(status().isBadRequest());
        // Publishing a file needs its own right.
        String own = JsonPath.read(as(post("/api/document/Task").contentType(MediaType.APPLICATION_JSON).content("{\"subject\": \"Mine " + suffix + "\"}"), worker)
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString(), "$.id");
        as(multipart("/api/core/files/upload").file("file", "x".getBytes()).param("documentType", "Task").param("documentId", own)
                .param("isPrivate", "false"), worker).andExpect(status().isForbidden());
        // Bad folders and stores are plain refusals.
        as(multipart("/api/core/files/upload").file("file", "x".getBytes()).param("documentType", "Task").param("documentId", own)
                .param("folderPath", "../../etc"), worker).andExpect(status().isBadRequest());
        as(multipart("/api/core/files/upload").file("file", "x".getBytes()).param("documentType", "Task").param("documentId", own)
                .param("storageProvider", "nowhere"), worker).andExpect(status().isBadRequest());
    }

    @Test
    void uploadsOfFormsNeverSavedAreRemoved() throws Exception {
        String draft = UUID.randomUUID().toString();
        String file = JsonPath.read(as(multipart("/api/core/files/upload").file("file", "x".getBytes()).param("documentType", "Task")
                .param("attachmentDraftId", draft), ADMIN).andExpect(status().isCreated()).andReturn().getResponse().getContentAsString(), "$.fileId");
        assertThat(cleanup.removeDraftFiles(LocalDateTime.now().plusMinutes(1))).isGreaterThanOrEqualTo(1);
        as(get("/api/core/files/" + file + "/content"), ADMIN).andExpect(status().isNotFound());
    }

    @Test
    void aGrantOnFileAloneListsOnlyFilesOfRecordsThatCanBeRead() throws Exception {
        Task task = task("Salaries");
        String file = file("Task", task.id);
        String viewer = user("filesonly", role("FilesOnly", "File", "\"has_read\": true"));
        as(get("/api/document/File?limit=200"), viewer).andExpect(status().isOk())
                .andExpect(content().string(Matchers.not(Matchers.containsString(file))));
        String reader = user("taskreader", role("TaskReader", "Task", "\"has_read\": true"));
        grant(roleOf(reader), "File", "\"has_read\": true");
        as(get("/api/document/File?limit=200"), reader).andExpect(status().isOk())
                .andExpect(content().string(Matchers.containsString(file)));
    }

    @Test
    void editingAFileCannotPublishItWithoutThePublishRight() throws Exception {
        Task task = task("Publish");
        String file = file("Task", task.id);
        String editor = user("fileeditor", role("FileEditor", "File", "\"has_read\": true, \"has_write\": true, \"has_create\": true"));
        grant(roleOf(editor), "Task", "\"has_read\": true, \"has_write\": true");
        as(put("/api/document/File/" + file).contentType(MediaType.APPLICATION_JSON).content("{\"is_private\": false}"), editor)
                .andExpect(status().isForbidden());
        as(post("/api/document/File").contentType(MediaType.APPLICATION_JSON).content("{\"file_name\": \"x.txt\", \"file_url\": \"/x\","
                + " \"attached_to_type\": \"Task\", \"attached_to_id\": \"" + task.id + "\", \"is_private\": false}"), editor)
                .andExpect(status().isForbidden());
        assertThat(jdbc.queryForObject("SELECT is_private FROM " + db.table("File") + " WHERE id = ?", Boolean.class, UUID.fromString(file))).isTrue();
    }

    private String roleOf(String email) {
        return jdbc.queryForObject("SELECT primary_role FROM " + db.table("User") + " WHERE email = ?", String.class, email);
    }

    private ResultActions upload(String actor, String target, String id) throws Exception {
        return as(multipart("/api/core/files/upload").file("file", "x".getBytes()).param("documentType", "Task").param(target, id), actor);
    }

    private int shares(Task task) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM " + db.table("RecordShare") + " WHERE ref_id = ?", Integer.class, task.id);
    }

    /** Share notices in someone's inbox; delivery follows the commit, so it may take a moment. */
    private List<String> shareNotices(String user) throws InterruptedException {
        List<String> titles = List.of();
        for (int attempt = 0; attempt < 50 && titles.isEmpty(); attempt++) {
            Thread.sleep(100);
            titles = jdbc.queryForList("SELECT title FROM " + db.table("UserNotification") + " WHERE owner = ? AND title LIKE '%shared%'", String.class, user);
        }
        return titles;
    }

    private record Task(String name, String id) {}

    private Task task(String label) throws Exception {
        return task(label, label + " " + suffix);
    }

    private Task task(String label, String subject) throws Exception {
        String body = as(post("/api/document/Task").contentType(MediaType.APPLICATION_JSON).content("{\"subject\": \"" + subject + "\"}"), ADMIN)
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        return new Task(JsonPath.read(body, "$.name"), JsonPath.read(body, "$.id"));
    }

    private ResultActions save(Task task, String subject, String actor) throws Exception {
        return as(put("/api/document/Task/" + task.name).contentType(MediaType.APPLICATION_JSON).content("{\"subject\": \"" + subject + "\"}"), actor);
    }

    private ResultActions share(Task task, String kind, String recipient, String access, Instant until, String actor) throws Exception {
        return as(post("/api/shares/Task/" + task.name).contentType(MediaType.APPLICATION_JSON).content("{\"recipientType\": \"" + kind
                + "\", \"recipient\": \"" + recipient + "\", \"access\": \"" + access + "\"" + (until == null ? "" : ", \"expiresAt\": \"" + until + "\"") + "}"), actor);
    }

    private ResultActions comment(Task task, String actor) throws Exception {
        return as(post("/api/document/Comment").contentType(MediaType.APPLICATION_JSON).content("{\"comment_type\": \"Comment\", \"reference_type\": \"Task\","
                + " \"reference_id\": \"" + task.id + "\", \"comment_by\": \"" + actor + "\", \"content\": \"Noted\"}"), actor);
    }

    private String file(String type, String id) throws Exception {
        return JsonPath.read(as(multipart("/api/core/files/upload").file("file", "note".getBytes()).param("documentType", type).param("documentId", id), ADMIN)
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString(), "$.fileId");
    }

    private String role(String label) throws Exception {
        return JsonPath.read(as(post("/api/document/Role").contentType(MediaType.APPLICATION_JSON).content("{\"role_name\": \"" + label + " " + suffix + "\"}"), ADMIN)
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString(), "$.id");
    }

    private String role(String label, String type, String rights) throws Exception {
        String role = role(label);
        grant(role, type, rights);
        return role;
    }

    private void grant(String role, String type, String rights) throws Exception {
        as(post("/api/document/RolePermission").contentType(MediaType.APPLICATION_JSON)
                .content("{\"role\": \"" + role + "\", \"document_type\": \"" + type + "\", " + rights + "}"), ADMIN).andExpect(status().isCreated());
    }

    private String user(String label, String role) throws Exception {
        String email = label + "-" + suffix + "@example.org";
        as(post("/api/document/User").contentType(MediaType.APPLICATION_JSON).content("{\"email\": \"" + email + "\", \"first_name\": \"" + label
                + "\", \"primary_role\": \"" + role + "\"}"), ADMIN).andExpect(status().isCreated());
        return email;
    }

    private ResultActions as(AbstractMockHttpServletRequestBuilder<?> request, String actor) throws Exception {
        return mvc.perform(request.header("X-Baobab-Tenant", "default").header("X-Baobab-Actor", actor));
    }
}
