package com.baobab.server.automation;

import com.baobab.core.Baobab;
import com.baobab.rpa.StartOptions;
import com.baobab.core.automation.*;
import com.baobab.core.document.BaobabDocument;
import com.baobab.core.security.*;
import com.baobab.core.service.DocumentService;
import com.baobab.server.BaobabServerApplication;
import com.baobab.server.config.BaobabSecurityBootstrapper;
import org.junit.jupiter.api.BeforeEach;
import tools.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.*;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.*;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.annotation.DirtiesContext;
import java.net.*;
import java.net.http.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.TimeUnit;
import static org.assertj.core.api.Assertions.*;

@SpringBootTest(classes = BaobabServerApplication.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties = {"baobab.automation.enabled=true", "baobab.automation.scan-interval-ms=100", "baobab.security.development-actor-auth-enabled=false"})
@ActiveProfiles("test") @Import(AutomationHttpIntegrationTest.App.class)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class AutomationHttpIntegrationTest {
    @LocalServerPort int port;
    @Autowired ObjectMapper mapper;
    final HttpClient http = HttpClient.newHttpClient();
    @TestConfiguration static class App {
        @Bean BaobabAuthenticationProvider testIdentity() { return request -> {
            if (!"synthetic-password".equals(request.password())) throw new BadCredentialsException("Wrong test password");
            return new BaobabAuthenticatedUser(request.username(), request.username(), request.username(), "Synthetic", request.tenantId(),
                request.username().equals("operator") ? Set.of("Automation Operator") : request.username().equals("viewer") ? Set.of("Automation Viewer")
                    : request.username().equals("supervisor") ? Set.of("Night Shift")
                    : request.username().equals("admin") ? Set.of("System Manager") : Set.of(), Map.of());
        }; }
        @Bean AutomationDefinition workflow() { return new AutomationDefinition("real-http", "1", "native", Map.of(
            "native", new AutomationDefinition.Node("fixture.native@1", Map.of("NEXT", "external")),
            "external", new AutomationDefinition.Node("external.verify@1", Map.of("VERIFIED", "done"))), Set.of("done")); }
        @Bean AutomationStep nativeStep() { return new AutomationStep() {
            public String implementation() { return "fixture.native@1"; }
            public StepResult execute(AutomationStepContext ctx) {
                ctx.checkControl(); ctx.saveCheckpoint(Map.of("native", "committed"));
                return StepResult.completed("NEXT", Map.of("native", true));
            }
        }; }
        /** A bot whose one step starts another bot as part of its own run: bots compose like app code. */
        @Bean AutomationDefinition parentBot() { return new AutomationDefinition("parent-bot", "1", "hand-off", Map.of(
            "hand-off", new AutomationDefinition.Node("fixture.hand-off@1", Map.of("HANDED_OFF", "done"))), Set.of("done")); }
        @Bean AutomationStep handOff() { return new AutomationStep() {
            public String implementation() { return "fixture.hand-off@1"; }
            public StepResult execute(AutomationStepContext ctx) {
                var child = Baobab.bots().start("real-http", null, "child-of:" + ctx.runId(), Map.of(), StartOptions.childOf(ctx.runId()));
                return StepResult.completed("HANDED_OFF", Map.of("child", child.get("id")));
            }
        }; }
        /** Stands in for a message queue: the test pushes messages through the submitter the framework hands over. */
        @Bean FakeQueue fakeQueue() { return new FakeQueue(); }
                @Bean AutomationWorkerGrant workerGrant() { return new AutomationWorkerGrant("tenant-a", "worker", Set.of("external.verify@1")); }
    }
    static final class FakeQueue implements AutomationIngressAdapter {
        volatile AutomationSubmitter submitter;
        public String name() { return "fake-queue"; }
        public void start(AutomationSubmitter submitter) { this.submitter = submitter; }
    }
    @Autowired FakeQueue queue;

    /** The roles the framework ships, in this test's own workspace. */
    @BeforeEach void roles() {
        security.ensureRole("tenant-a", "Automation Operator", "", List.of(
            new BaobabSecurityBootstrapper.RoleGrant("core", "AutomationRun", true, false, false, false, false, Set.of("operate"))));
        security.ensureRole("tenant-a", "Automation Viewer", "", List.of(
            new BaobabSecurityBootstrapper.RoleGrant("core", "AutomationRun", true, false, false, false, false, Set.of())));
    }

    @Test void messagesFromAnIngressAdapterStartOneRunPerBusinessKey() throws Exception {
        assertThat(queue.submitter).as("the framework started the adapter").isNotNull();
        String first = queue.submitter.submit("tenant-a", "operator", "real-http", null, "message-42", Map.of("from", "queue"), RunOrigin.NONE);
        String again = queue.submitter.submit("tenant-a", "operator", "real-http", null, "message-42", Map.of("from", "queue"), RunOrigin.NONE);
        assertThat(again).as("a redelivered message is accepted once").isEqualTo(first);
        String admin = login("admin");
        String body = "[]";
        for (int i = 0; i < 200 && !body.contains("message-42"); i++) {
            body = request("GET", "/api/document/AutomationRun?instance_key=message-42", admin, null).body();
            Thread.sleep(25);
        }
        assertThat(mapper.readTree(body)).hasSize(1);
        assertThat(body).contains("\"actor\":\"operator\"");
    }
    /** Roles are the administrator's own: what counts is the permission, not what the role is called. */
    @Test void anyRoleGivenTheOperateActionControlsRuns() throws Exception {
        var submission = Map.of("workflow", "real-http", "version", "1", "instanceKey", "night-shift", "input", Map.of());
        security.ensureRole("tenant-a", "Night Shift", "", List.of(
            new BaobabSecurityBootstrapper.RoleGrant("core", "AutomationRun", true, false, false, false, false, Set.of())));
        assertThat(request("POST", "/api/automation/runs", login("supervisor"), submission).statusCode()).isEqualTo(403);
        security.ensureRole("tenant-a", "Night Shift", "", List.of(
            new BaobabSecurityBootstrapper.RoleGrant("core", "AutomationRun", true, false, false, false, false, Set.of("operate"))));
        permissions.invalidateAll();
        var started = request("POST", "/api/automation/runs", login("supervisor"), submission);
        assertThat(started.statusCode()).withFailMessage(started.body()).isEqualTo(200);
        assertThat(documents.declaredActions("AutomationRun")).contains("operate");
    }
    /** Baobab.bots() from Java: one run per key, busy while unfinished, commands, and a bot step starting another bot. */
    @Test void javaApiStartsOncePerKeyAndABotStepStartsAnotherBot() throws Exception {
        // The bot's own user ("bot profile"): a stored user whose role the administrator chose. Code running as it,
        // including the bot's steps, has that role's rights.
        var created = request("POST", "/api/document/User", login("admin"),
                Map.of("email", "bot.runner@example.org", "first_name", "Bot", "primary_role", "Automation Operator"));
        assertThat(created.statusCode()).withFailMessage(created.body()).isIn(200, 201, 409);
        var operator = new TenantExecution("tenant-a", "bot.runner@example.org", Set.of(), false);
        var first = TenantContext.callAs(operator, () -> Baobab.bots().start("real-http", null, "java-key-1", Map.of()));
        var again = TenantContext.callAs(operator, () -> Baobab.bots().start("real-http", null, "java-key-1", Map.of()));
        assertThat(again.get("id")).isEqualTo(first.get("id"));
        assertThat(TenantContext.callAs(operator, () -> Baobab.bots().busy("real-http"))).isTrue();
        assertThat(TenantContext.callAs(operator, () -> Baobab.bots().stop((String) first.get("id"))).get("control")).isEqualTo("STOP");

        var parent = TenantContext.callAs(operator, () -> Baobab.bots().start("parent-bot", null, "parent-1", Map.of()));
        String body = "[]";
        for (int i = 0; i < 200 && mapper.readTree(body).isEmpty(); i++) {
            body = request("GET", "/api/document/AutomationRun?parent_run=" + parent.get("id"), login("admin"), null).body();
            Thread.sleep(25);
        }
        // Runs about a record can be asked for by the record's name; a record the caller cannot reach matches nothing.
        var byName = request("GET", "/api/document/AutomationRun?reference_type=User&reference_name=nobody@example.org", login("admin"), null);
        assertThat(mapper.readTree(byName.body())).isEmpty();
        assertThat(request("GET", "/api/document/AutomationRun?reference_name=x", login("admin"), null).statusCode()).isEqualTo(400);
        var children = mapper.readTree(body);
        assertThat(children).hasSize(1);
        assertThat(children.get(0).get("workflow").asString("")).isEqualTo("real-http");
        assertThat(children.get(0).get("instance_key").asString("")).isEqualTo("child-of:" + parent.get("id"));
    }

    @Autowired BaobabSecurityBootstrapper security;
    @Autowired BaobabPermissionCache permissions;
    @Autowired DocumentService<BaobabDocument> documents;
    String url() { return "http://127.0.0.1:" + port; }
    HttpResponse<String> request(String method, String path, String token, Object body) throws Exception {
        var builder = HttpRequest.newBuilder(URI.create(url() + path)).header("X-Baobab-Tenant", "tenant-a")
            .header("X-Baobab-Automation-Protocol", "experimental-1").header("Content-Type", "application/json");
        if (token != null) builder.header("Authorization", "Bearer " + token);
        return http.send(builder.method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(mapper.writeValueAsString(body))).build(), HttpResponse.BodyHandlers.ofString());
    }
    String login(String username) throws Exception {
        var response = request("POST", "/api/auth/login", null, Map.of("username", username, "password", "synthetic-password"));
        assertThat(response.statusCode()).withFailMessage(response.body()).isEqualTo(200);
        return mapper.readTree(response.body()).get("accessToken").asString("");
    }
    /**
     * The whole protocol over real HTTP and Spring Security: an operator starts a run, its native step runs inside the
     * server, then an external worker, signed in as its own user, takes the next step with POST /work and reports with
     * POST /work/{assignment}. Readers see runs through the document API without their contents.
     */
    @Test void startWorkAndReadOverHttp() throws Exception {
        assertThat(request("POST", "/api/automation/runs", null, Map.of()).statusCode()).isEqualTo(401);
        String operator = login("operator"), worker = login("worker"), viewer = login("viewer");
        var submission = request("POST", "/api/automation/runs", operator, Map.of("workflow", "real-http", "version", "1", "instanceKey", "real-api", "input", Map.of("customer", "synthetic")));
        assertThat(submission.statusCode()).withFailMessage(submission.body()).isEqualTo(200);
        String id = mapper.readTree(submission.body()).get("id").asString("");
        // The native step runs in the server; wait until the run waits for the external step.
        for (int i = 0; i < 200; i++) {
            var state = mapper.readTree(request("GET", "/api/document/AutomationRun/" + id, operator, null).body());
            if ("external".equals(state.path("node").asString("")) && "READY".equals(state.path("state").asString(""))) break;
            Thread.sleep(25);
        }
        assertThat(request("GET", "/api/document/AutomationRun/" + id, worker, null).statusCode()).isEqualTo(403);
        assertThat(mapper.readTree(request("GET", "/api/document/AutomationRun/" + id, viewer, null).body()).hasNonNull("input")).as("a reader sees that a run exists, not its input").isFalse();
        assertThat(request("POST", "/api/automation/runs/" + id + "/commands", viewer, Map.of("command", "stop")).statusCode()).isEqualTo(403);

        // The worker says it is alive and takes the step it serves.
        var take = request("POST", "/api/automation/work", worker, Map.of("implementation", "external.verify@1", "incarnation", "worker-1",
            "leaseSeconds", 60, "label", "Verifier", "implementations", List.of("external.verify@1")));
        assertThat(take.statusCode()).withFailMessage(take.body()).isEqualTo(200);
        var claim = mapper.readTree(take.body());
        assertThat(claim.path("runId").asString("")).isEqualTo(id);
        assertThat(claim.path("input").path("customer").asString("")).isEqualTo("synthetic");
        String assignment = claim.path("assignment").path("id").asString("");

        var beat = mapper.readTree(request("POST", "/api/automation/work/" + assignment, worker, Map.of("type", "heartbeat", "incarnation", "worker-1")).body());
        assertThat(beat.path("control").asString("")).isEqualTo("RUN");
        assertThat(request("POST", "/api/automation/work/" + assignment, worker, Map.of("type", "checkpoint", "incarnation", "worker-1",
            "messageId", "cp-1", "sequence", 1, "checkpoint", Map.of("verified", "half"))).statusCode()).isEqualTo(200);
        assertThat(request("POST", "/api/automation/work/" + assignment, viewer, Map.of("type", "heartbeat", "incarnation", "worker-1")).statusCode())
            .as("only the worker holding the assignment reports on it").isEqualTo(403);
        var result = Map.of("type", "result", "incarnation", "worker-1", "messageId", "result-1",
            "result", Map.of("status", "completed", "code", "VERIFIED", "effect", "confirmed", "output", Map.of("verified", true)));
        var done = request("POST", "/api/automation/work/" + assignment, worker, result);
        assertThat(done.statusCode()).withFailMessage(done.body()).isEqualTo(200);
        assertThat(mapper.readTree(done.body()).path("state").asString("")).isEqualTo("COMPLETED");
        assertThat(mapper.readTree(request("POST", "/api/automation/work/" + assignment, worker, result).body()).path("state").asString(""))
            .as("a result sent twice counts once").isEqualTo("COMPLETED");
        assertThat(request("POST", "/api/automation/work/" + assignment, worker, Map.of("type", "shout")).statusCode()).isEqualTo(400);

        var completed = mapper.readTree(request("GET", "/api/document/AutomationRun/" + id, operator, null).body());
        assertThat(completed.path("state").asString("")).isEqualTo("COMPLETED");
        assertThat(mapper.readTree(completed.path("attempts").asString("[]")).size()).isEqualTo(2);
        assertThat(mapper.readTree(completed.path("checkpoint").asString("{}")).path("verified").asString("")).as("the last checkpoint is the worker's").isEqualTo("half");

        // Listed, filtered and never written through the ordinary document API.
        String admin = login("admin");
        var listed = request("GET", "/api/document/AutomationRun?state=COMPLETED&workflow=real-http", admin, null);
        assertThat(listed.statusCode()).withFailMessage(listed.body()).isEqualTo(200);
        assertThat(listed.body()).contains(id);
        assertThat(request("GET", "/api/document/AutomationRun?state=PAUSED", admin, null).body()).doesNotContain(id);
        var write = request("PUT", "/api/document/AutomationRun/" + id, admin, Map.of("state", "READY"));
        assertThat(write.statusCode()).withFailMessage(write.body()).isBetween(400, 499);
        var bots = request("GET", "/api/document/AutomationBot", admin, null);
        assertThat(bots.statusCode()).withFailMessage(bots.body()).isEqualTo(200);
        assertThat(bots.body()).contains("real-http@1");

        // The home summary: what this person may do, counts and the worker that just reported.
        var overview = mapper.readTree(request("GET", "/api/automation/overview", operator, null).body());
        assertThat(overview.path("operate").asBoolean()).isTrue();
        assertThat(overview.path("workers").toString()).contains("Verifier");
        assertThat(mapper.readTree(request("GET", "/api/automation/overview", viewer, null).body()).path("operate").asBoolean()).isFalse();
    }

    @Test void operatorCommandsPauseResumeAndStop() throws Exception {
        String operator = login("operator");
        var started = request("POST", "/api/automation/runs", operator, Map.of("workflow", "real-http", "version", "1", "instanceKey", "commands", "input", Map.of()));
        String id = mapper.readTree(started.body()).get("id").asString("");
        var paused = request("POST", "/api/automation/runs/" + id + "/commands", operator, Map.of("command", "pause"));
        assertThat(paused.statusCode()).withFailMessage(paused.body()).isEqualTo(200);
        assertThat(mapper.readTree(paused.body()).path("control").asString("")).isEqualTo("PAUSE");
        assertThat(mapper.readTree(request("POST", "/api/automation/runs/" + id + "/commands", operator, Map.of("command", "stop")).body())
            .path("control").asString("")).isEqualTo("STOP");
        assertThat(request("POST", "/api/automation/runs/" + id + "/commands", operator, Map.of("command", "explode")).statusCode()).isEqualTo(400);
    }
}
