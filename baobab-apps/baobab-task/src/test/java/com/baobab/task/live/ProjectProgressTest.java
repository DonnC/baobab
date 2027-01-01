package com.baobab.task.live;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.baobab.core.security.TenantContext;
import com.baobab.core.security.TenantExecution;
import com.baobab.task.service.ProjectService;
import com.baobab.test.BaobabAppTest;
import com.baobab.test.BaobabTestClient;
import com.jayway.jsonpath.JsonPath;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

/**
 * Finishing a task reaches the project's shared progress through a stream and coalesce, and the team numbers through a
 * ranking and a unique count.
 */
@BaobabAppTest
class ProjectProgressTest {
    @Autowired private BaobabTestClient client;
    @Autowired private ProjectService projects;

    private final String suffix = UUID.randomUUID().toString().substring(0, 8);

    @Test
    void finishingATaskUpdatesTheProjectsCachedProgressAndTheTeamNumbers() throws Exception {
        String assignee = JsonPath.read(client.asAdmin().post("/api/document/User", "{\"email\": \"maker-" + suffix
                + "@example.org\", \"first_name\": \"Chipo\"}").andExpect(status().isCreated()).andReturn().getResponse().getContentAsString(), "$.id");
        String project = JsonPath.read(client.asAdmin().post("/api/document/Project", "{\"project_name\": \"Progress " + suffix
                + "\", \"status\": \"Draft\", \"start_date\": \"2027-01-04\"}").andExpect(status().isCreated()).andReturn().getResponse().getContentAsString(), "$.name");
        String projectId = JsonPath.read(client.asAdmin().get("/api/document/Project/" + project).andReturn().getResponse().getContentAsString(), "$.id");
        String task = null;
        for (int i = 0; i < 2; i++) {
            task = JsonPath.read(client.asAdmin().post("/api/document/Task", "{\"subject\": \"Step " + i + " " + suffix
                    + "\", \"project\": \"" + projectId + "\", \"assigned_to\": \"" + assignee + "\"}")
                    .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString(), "$.name");
        }

        long before = done(project);
        assertThat(total(project)).isEqualTo(2);
        assertThat(done(project)).as("read again from the cache").isEqualTo(before);

        client.asAdmin().put("/api/document/Task/" + task, "{\"status\": \"Done\"}").andExpect(status().isOk());
        long after = before;
        for (int i = 0; i < 100 && after == before; i++) {
            Thread.sleep(100);
            after = done(project);
        }
        assertThat(after).as("the stream and coalesce dropped the cached count").isEqualTo(before + 1);

        String team = client.asAdmin().get("/api/task/portal/team").andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        List<String> top = JsonPath.read(team, "$.doneThisMonth[*].member");
        assertThat(top).contains(assignee);
        assertThat(JsonPath.<Integer>read(team, "$.peopleToday")).isPositive();
    }

    private long done(String project) {
        return progress(project).tasksByStatus().getOrDefault("Done", 0L);
    }

    private long total(String project) {
        return progress(project).tasksByStatus().values().stream().mapToLong(Long::longValue).sum();
    }

    /** As the site's administrator, who may read every project: progress is checked with @BaobabCan first. */
    private ProjectService.Progress progress(String project) {
        var context = SecurityContextHolder.createEmptyContext();
        var auth = new TestingAuthenticationToken(BaobabTestClient.ADMIN, "n/a");
        auth.setAuthenticated(true);
        context.setAuthentication(auth);
        SecurityContextHolder.setContext(context);
        try {
            return TenantContext.callAs(new TenantExecution("default", BaobabTestClient.ADMIN,
                    Set.of("System Manager"), false), () -> projects.progress(project));
        } finally {
            SecurityContextHolder.clearContext();
        }
    }
}
