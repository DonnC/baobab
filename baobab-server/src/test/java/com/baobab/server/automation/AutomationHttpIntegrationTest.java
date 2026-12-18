package com.baobab.server.automation;

import com.baobab.core.automation.*;
import com.baobab.core.security.*;
import com.baobab.server.BaobabServerApplication;
import com.baobab.server.config.BaobabSecurityBootstrapper;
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
    @org.junit.jupiter.api.BeforeEach void roles() {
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
    @Autowired BaobabSecurityBootstrapper security;
    @Autowired BaobabPermissionCache permissions;
    @Autowired com.baobab.core.service.DocumentService<com.baobab.core.document.BaobabDocument> documents;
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
    @Test void actualSpringSecurityDispatchPythonSdkAndDeskTransport() throws Exception {
        assertThat(request("GET", "/api/automation/runs", null, null).statusCode()).isEqualTo(401);
        String operator = login("operator"), worker = login("worker"), viewer = login("viewer");
        var submission = request("POST", "/api/automation/runs", operator, Map.of("workflow", "real-http", "version", "1", "instanceKey", "real-api", "input", Map.of("customer", "synthetic")));
        assertThat(submission.statusCode()).withFailMessage(submission.body()).isEqualTo(200);
        String id = mapper.readTree(submission.body()).get("id").asString("");
        for (int i = 0; i < 200; i++) {
            var state = mapper.readTree(request("GET", "/api/automation/runs/" + id, operator, null).body());
            if (state.get("node").asString("").equals("external") && state.get("state").asString("").equals("READY")) break;
            Thread.sleep(25);
        }
        assertThat(request("GET", "/api/automation/runs/" + id, worker, null).statusCode()).isEqualTo(403);
        assertThat(mapper.readTree(request("GET", "/api/automation/runs/" + id, viewer, null).body()).get("input").isEmpty()).isTrue();
        assertThat(request("POST", "/api/automation/runs/" + id + "/control/STOP", viewer, Map.of()).statusCode()).isEqualTo(403);
        Path root = Path.of(System.getProperty("user.dir")).toAbsolutePath();
        if (!Files.isDirectory(root.resolve("sdk/python/rpa"))) root = root.getParent();
        Path python = System.getenv("BAOBAB_TEST_PYTHON") == null ? root.resolve("baobab-cli/.venv/" + (System.getProperty("os.name").startsWith("Windows") ? "Scripts/python.exe" : "bin/python")) : Path.of(System.getenv("BAOBAB_TEST_PYTHON"));
        var process = new ProcessBuilder(python.toString(), root.resolve("scripts/automation/external_worker_smoke.py").toString()).redirectErrorStream(true);
        process.environment().put("PYTHONPATH", root.resolve("sdk/python/rpa/src").toString());
        process.environment().put("AUTOMATION_TEST_URL", url()); process.environment().put("AUTOMATION_TEST_RUN", id);
        process.environment().put("AUTOMATION_TEST_TOKEN", worker); process.environment().put("AUTOMATION_TEST_TENANT", "tenant-a");
        run(process, 60);
        var completed = mapper.readTree(request("GET", "/api/automation/runs/" + id, operator, null).body());
        assertThat(completed.get("state").asString("")).isEqualTo("COMPLETED");
        assertThat(completed.get("attempts").size()).isEqualTo(2);
        assertThat(completed.get("checkpoint").get("native").asString("")).isEqualTo("committed");

        // The same run through the ordinary document API: read, filter, never written.
        operator = login("admin");
        var document = request("GET", "/api/document/AutomationRun/" + id, operator, null);
        assertThat(document.statusCode()).withFailMessage(document.body()).isEqualTo(200);
        assertThat(document.body()).contains("COMPLETED").contains("real-api");
        var listed = request("GET", "/api/document/AutomationRun?state=COMPLETED&workflow=real-http", operator, null);
        assertThat(listed.statusCode()).withFailMessage(listed.body()).isEqualTo(200);
        assertThat(listed.body()).contains(id);
        assertThat(request("GET", "/api/document/AutomationRun?state=PAUSED", operator, null).body()).doesNotContain(id);
        var write = request("PUT", "/api/document/AutomationRun/" + id, operator, Map.of("state", "READY"));
        assertThat(write.statusCode()).withFailMessage(write.body()).isBetween(400, 499);
        assertThat(request("GET", "/api/document/AutomationRun/" + id, operator, null).body()).contains("COMPLETED");
        var bots = request("GET", "/api/document/AutomationBot", operator, null);
        assertThat(bots.statusCode()).withFailMessage(bots.body()).isEqualTo(200);
        assertThat(bots.body()).contains("real-http@1");
        if ("1".equals(System.getenv("BAOBAB_AUTOMATION_DESK_SMOKE"))) {
            var desk = new ProcessBuilder(python.toString(), root.resolve("scripts/automation/desk_smoke.py").toString()).redirectErrorStream(true);
            desk.environment().put("AUTOMATION_TEST_URL", url()); desk.environment().put("AUTOMATION_TEST_TOKEN", operator);
            desk.environment().put("AUTOMATION_TEST_TENANT", "tenant-a"); run(desk, 90);
        }
    }
    void run(ProcessBuilder builder, int seconds) throws Exception {
        var process = builder.start(); boolean finished = process.waitFor(seconds, TimeUnit.SECONDS);
        if (!finished) process.destroyForcibly();
        assertThat(finished).isTrue();
        assertThat(process.exitValue()).withFailMessage(new String(process.getInputStream().readAllBytes())).isZero();
    }
}
