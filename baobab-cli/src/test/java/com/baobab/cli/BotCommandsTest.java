package com.baobab.cli;

import com.baobab.core.utils.BaobabJsonUtils;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import picocli.CommandLine;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** `baobab bot` speaks the automation REST: what it sends, and to which endpoint. */
class BotCommandsTest {
    private HttpServer server;
    private final List<String> calls = new ArrayList<>();
    private final List<Map<String, Object>> bodies = new ArrayList<>();

    @BeforeEach
    void serve() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            calls.add(exchange.getRequestMethod() + " " + exchange.getRequestURI() + " protocol=" + exchange.getRequestHeaders().getFirst("X-Baobab-Automation-Protocol"));
            if (!body.isBlank()) bodies.add(BaobabJsonUtils.toMap(body));
            String answer = exchange.getRequestURI().getPath().startsWith("/api/document/AutomationRun") && exchange.getRequestURI().getPath().length() > 28
                    ? "{\"name\":\"run-1\",\"workflow\":\"supplier-onboarding\",\"version\":\"1\",\"state\":\"PAUSED\",\"history\":\"[]\"}"
                    : exchange.getRequestURI().getPath().startsWith("/api/document/") ? "[]"
                    : "{\"id\":\"run-1\",\"state\":\"READY\",\"control\":\"PAUSE\"}";
            byte[] bytes = answer.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, bytes.length);
            exchange.getResponseBody().write(bytes);
            exchange.close();
        });
        server.start();
    }

    @AfterEach
    void stop() {
        server.stop(0);
    }

    private int run(String... args) {
        List<String> all = new ArrayList<>(List.of(args));
        all.addAll(List.of("--url", "http://127.0.0.1:" + server.getAddress().getPort()));
        return new CommandLine(new BaobabCli()).execute(all.toArray(String[]::new));
    }

    @Test
    void startSendsTheBotKeyInputAndReference() {
        assertThat(run("bot", "start", "supplier-onboarding", "--key", "REQ-1007", "--input", "{\"priority\":\"normal\"}", "--reference", "Supplier/SUP-0042")).isZero();
        assertThat(calls).containsExactly("POST /api/automation/runs protocol=experimental-1");
        assertThat(bodies.getFirst()).containsEntry("workflow", "supplier-onboarding").containsEntry("instanceKey", "REQ-1007")
                .containsEntry("referenceType", "Supplier").containsEntry("reference", "SUP-0042")
                .containsEntry("input", Map.of("priority", "normal"));
    }

    @Test
    void controlSendsOneCommandAndRunsReadTheDocuments() {
        assertThat(run("bot", "control", "run-1", "pause")).isZero();
        assertThat(run("bot", "runs", "--bot", "supplier-onboarding", "--state", "blocked")).isZero();
        assertThat(run("bot", "run", "run-1")).isZero();
        assertThat(calls).containsExactly(
                "POST /api/automation/runs/run-1/commands protocol=experimental-1",
                "GET /api/document/AutomationRun?limit=20&workflow=supplier-onboarding&state=BLOCKED protocol=null",
                "GET /api/document/AutomationRun/run-1 protocol=null");
        assertThat(bodies.getFirst()).containsEntry("command", "pause");
    }

    @Test
    void inputMustBeAJsonObject() {
        assertThat(BotCommands.input(null)).isEmpty();
        assertThat(BotCommands.input("{\"a\":1}")).containsEntry("a", 1);
        assertThatThrownBy(() -> BotCommands.input("[1]")).hasMessageContaining("JSON object");
    }
}
