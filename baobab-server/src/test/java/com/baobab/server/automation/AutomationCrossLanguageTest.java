package com.baobab.server.automation;

import com.baobab.core.automation.*;
import com.baobab.core.security.*;
import tools.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import java.net.InetSocketAddress;
import java.nio.file.*;
import java.time.Clock;
import java.util.*;
import java.util.concurrent.TimeUnit;
import static org.assertj.core.api.Assertions.*;

@org.junit.jupiter.api.extension.ExtendWith(AutomationRoles.class)
class AutomationCrossLanguageTest {
    @Test void javaAppAndPythonWorkerExecuteTheSameDurableFlowOverHttp() throws Exception {
        Path root = Path.of(System.getProperty("user.dir")).toAbsolutePath();
        if (!Files.isDirectory(root.resolve("sdk/python/rpa"))) root = root.getParent();
        Path python = System.getenv("BAOBAB_TEST_PYTHON") == null
            ? root.resolve("baobab-cli/.venv/Scripts/python.exe") : Path.of(System.getenv("BAOBAB_TEST_PYTHON"));
        if (!Files.isRegularFile(python)) python = root.resolve("baobab-cli/.venv/bin/python");
        assertThat(python).exists();
        var mapper = tools.jackson.databind.json.JsonMapper.builderWithJackson2Defaults().build();
        var store = new JdbcAutomationStore(new JdbcTemplate(new DriverManagerDataSource("jdbc:h2:mem:" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1", "sa", "")), mapper);
        var engine = new AutomationEngine(store, mapper, Clock.systemUTC());
        var definition = new AutomationDefinition("mixed", "1", "lookup", Map.of(
            "lookup", new AutomationDefinition.Node("native.lookup@1", Map.of("FOUND", "verify")),
            "verify", new AutomationDefinition.Node("external.verify@1", Map.of("VERIFIED", "done"))), Set.of("done"));
        TenantContext.setCurrent(new TenantExecution("tenant-a", "operator", Set.of("System Manager"), false));
        AutomationRun run;
        try {
            run = engine.submit(definition, "synthetic", Map.of("customer", "synthetic"));
            var step = new AutomationStep() {
                public String implementation() { return "native.lookup@1"; }
                public StepResult execute(AutomationStepContext context) { return StepResult.completed("FOUND", Map.of()); }
            };
            new NativeAutomationExecutor(engine, List.of(step), List.of()).execute(run.id);
        } finally { TenantContext.clear(); }
        var beans = new StaticListableBeanFactory(Map.of("grant", new AutomationWorkerGrant("tenant-a", "worker", Set.of("external.verify@1"))));
        var controller = new AutomationController(engine, store, beans.getBeanProvider(AutomationDefinition.class), beans.getBeanProvider(AutomationWorkerGrant.class), tools.jackson.databind.json.JsonMapper.builderWithJackson2Defaults().build());
        // Test-only real HTTP transport: production uses the existing Spring authentication filters.
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api/automation/runs/", exchange -> {
            try {
                if (!"Bearer synthetic-token".equals(exchange.getRequestHeaders().getFirst("Authorization"))) { exchange.sendResponseHeaders(401, -1); return; }
                TenantContext.setCurrent(new TenantExecution("tenant-a", "worker", Set.of(), false));
                String action = exchange.getRequestURI().getPath().substring(exchange.getRequestURI().getPath().lastIndexOf('/') + 1);
                byte[] input = exchange.getRequestBody().readAllBytes();
                Object result = switch (action) {
                    case "claim" -> controller.claim(run.id, mapper.readValue(input, AutomationController.Claim.class));
                    case "heartbeat" -> controller.heartbeat(run.id, mapper.readValue(input, AutomationController.Renewal.class));
                    case "result" -> controller.result(run.id, mapper.readValue(input, AutomationController.Result.class));
                    default -> throw new IllegalArgumentException("Unknown test action");
                };
                byte[] body = mapper.writeValueAsBytes(result);
                exchange.sendResponseHeaders(200, body.length); exchange.getResponseBody().write(body);
            } catch (Exception failure) { exchange.sendResponseHeaders(500, -1); }
            finally { TenantContext.clear(); exchange.close(); }
        });
        server.start();
        try {
            var process = new ProcessBuilder(python.toString(), root.resolve("scripts/automation/external_worker_smoke.py").toString()).redirectErrorStream(true);
            process.environment().put("PYTHONPATH", root.resolve("sdk/python/rpa/src").toString());
            process.environment().put("AUTOMATION_TEST_URL", "http://127.0.0.1:" + server.getAddress().getPort());
            process.environment().put("AUTOMATION_TEST_RUN", run.id);
            var child = process.start();
            boolean finished = child.waitFor(45, TimeUnit.SECONDS);
            if (!finished) child.destroyForcibly();
            assertThat(finished).isTrue();
            assertThat(child.exitValue()).withFailMessage(new String(child.getInputStream().readAllBytes())).isZero();
            TenantContext.setCurrent(new TenantExecution("tenant-a", "operator", Set.of(), false));
            var saved = engine.get(run.id);
            assertThat(saved.state).isEqualTo(AutomationRun.State.COMPLETED);
            assertThat(saved.attempts).hasSize(2);
        } finally { server.stop(0); TenantContext.clear(); }
    }
}
