package com.baobab.task.project;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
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
import java.util.concurrent.Callable;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.ResultActions;

/** A project's sponsor activates that project, and only that one, without the Project Lead role. */
@BaobabAppTest
class ProjectSponsorTest {
    @Autowired private BaobabTestClient client;
    @Autowired private ProjectService projects;

    private final String suffix = UUID.randomUUID().toString().substring(0, 8);

    @Test
    void theSponsorActivatesTheirProjectAndGetsItsBrief() throws Exception {
        String role = id(client.asAdmin().post("/api/document/Role", "{\"role_name\": \"Sponsors " + suffix + "\"}"));
        String sponsorEmail = "sponsor-" + suffix + "@example.org", otherEmail = "other-" + suffix + "@example.org";
        String sponsor = user(sponsorEmail, role), other = user(otherEmail, role);
        String theirs = project("Rollout", sponsor), notTheirs = project("Elsewhere", null);

        client.as(sponsorEmail).get("/api/document/Project/" + theirs).andExpect(status().isOk());
        client.as(sponsorEmail).get("/api/document/Project/" + notTheirs).andExpect(status().is4xxClientError());
        client.as(sponsorEmail).post("/api/document/Project/" + notTheirs + "/method/activate", "{}").andExpect(status().is4xxClientError());
        client.as(sponsorEmail).post("/api/document/Project/" + theirs + "/method/activate", "{}")
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("Active"));
        // Activating keeps every other field, including ones the Java class has no property for.
        client.asAdmin().get("/api/document/Project/" + theirs).andExpect(jsonPath("$.sponsor").value(sponsor));
        // Sponsoring never gives editing.
        client.as(sponsorEmail).put("/api/document/Project/" + theirs, "{\"description\": \"changed\"}").andExpect(status().is4xxClientError());

        // The brief is printed and attached once the activation is saved.
        // MockMvc encodes the address itself.
        String files = "/api/document/File?limit=100&filters=[[\"attached_to_type\",\"=\",\"Project\"]]";
        List<String> briefs = List.of();
        for (int i = 0; i < 50 && briefs.isEmpty(); i++) {
            Thread.sleep(200);
            briefs = JsonPath.read(client.asAdmin().get(files).andReturn().getResponse().getContentAsString(), "$[*].file_name");
        }
        assertThat(briefs).anyMatch(file -> file.startsWith("Rollout") && file.endsWith(suffix + "-brief.pdf"));

        // The progress check asks about that project first.
        // Activation gave the project its first task.
        assertThat(signedInAs(sponsorEmail, () -> projects.progress(theirs)).tasksByStatus().values().stream().mapToLong(Long::longValue).sum()).isEqualTo(1);
        assertThatThrownBy(() -> signedInAs(sponsorEmail, () -> projects.progress(notTheirs))).isInstanceOf(AccessDeniedException.class);

        // A new sponsor takes the right over.
        client.asAdmin().put("/api/document/Project/" + theirs, "{\"sponsor\": \"" + other + "\"}").andExpect(status().isOk());
        client.as(sponsorEmail).get("/api/document/Project/" + theirs).andExpect(status().is4xxClientError());
        client.as(otherEmail).get("/api/document/Project/" + theirs).andExpect(status().isOk());
    }

    private String project(String label, String sponsor) throws Exception {
        return JsonPath.read(client.asAdmin().post("/api/document/Project", "{\"project_name\": \"" + label + " " + suffix
                + "\", \"status\": \"Draft\", \"start_date\": \"2027-01-04\"" + (sponsor == null ? "" : ", \"sponsor\": \"" + sponsor + "\"") + "}")
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString(), "$.name");
    }

    private String user(String email, String role) throws Exception {
        return id(client.asAdmin().post("/api/document/User", "{\"email\": \"" + email + "\", \"first_name\": \"Sam\", \"primary_role\": \"" + role + "\"}"));
    }

    private static String id(ResultActions created) throws Exception {
        return JsonPath.read(created.andExpect(status().isCreated()).andReturn().getResponse().getContentAsString(), "$.id");
    }

    private static <T> T signedInAs(String user, Callable<T> work) {
        var context = SecurityContextHolder.createEmptyContext();
        var auth = new TestingAuthenticationToken(user, "n/a");
        auth.setAuthenticated(true);
        context.setAuthentication(auth);
        SecurityContextHolder.setContext(context);
        try {
            return TenantContext.callAs(new TenantExecution("default", user, Set.of(), false), () -> {
                try {
                    return work.call();
                } catch (RuntimeException exception) {
                    throw exception;
                } catch (Exception exception) {
                    throw new IllegalStateException(exception);
                }
            });
        } finally {
            SecurityContextHolder.clearContext();
        }
    }
}
