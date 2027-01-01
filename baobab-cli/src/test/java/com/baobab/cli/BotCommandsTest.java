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

/** `baobab bot` speaks the bots REST and reads the Bot, BotRun and BotRunStep documents: what it sends, and where. */
class BotCommandsTest {
    private HttpServer server;
    private final List<String> calls = new ArrayList<>();
    private final List<Map<String, Object>> bodies = new ArrayList<>();

    @BeforeEach
    void serve() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            calls.add(exchange.getRequestMethod() + " " + exchange.getRequestURI().getPath()
                    + (exchange.getRequestURI().getQuery() == null ? "" : "?" + exchange.getRequestURI().getQuery()));
            if (!body.isBlank()) bodies.add(BaobabJsonUtils.toMap(body));
            String path = exchange.getRequestURI().getPath();
            String answer = path.equals("/api/document/Bot/supplier-onboarding") ? "{\"id\":\"bot-id-1\",\"bot_name\":\"supplier-onboarding\"}"
                    : path.equals("/api/document/BotRun/BR-1") ? "{\"id\":\"run-id-1\",\"name\":\"BR-1\",\"state\":\"Waiting\"}"
                    : path.startsWith("/api/document/") ? "[]"
                    : "{\"id\":\"BR-1\",\"state\":\"Queued\"}";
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
    void startSendsTheKeyInputAndRecord() {
        assertThat(run("bot", "start", "supplier-onboarding", "--key", "REQ-1007", "--input", "{\"priority\":\"normal\"}", "--record", "Supplier/SUP-0042")).isZero();
        assertThat(calls).containsExactly("POST /api/bots/supplier-onboarding/runs");
        assertThat(bodies.getFirst()).containsEntry("key", "REQ-1007").containsEntry("reference_type", "Supplier")
                .containsEntry("reference_name", "SUP-0042").containsEntry("input", Map.of("priority", "normal"));
    }

    @Test
    void controlSendsOneCommandAndRunsReadTheDocuments() {
        assertThat(run("bot", "control", "BR-1", "signal", "--signal", "approved", "--data", "{\"by\":\"ops\"}")).isZero();
        assertThat(run("bot", "runs", "--bot", "supplier-onboarding", "--state", "Waiting")).isZero();
        assertThat(run("bot", "run", "BR-1")).isZero();
        assertThat(calls).containsExactly(
                "POST /api/bots/runs/BR-1/commands",
                "GET /api/document/Bot/supplier-onboarding",
                "GET /api/document/BotRun?limit=20&order_by=created_at&order=desc&filters=[[\"bot\",\"=\",\"bot-id-1\"],[\"state\",\"=\",\"Waiting\"]]",
                "GET /api/document/BotRun/BR-1",
                "GET /api/document/BotRunStep?limit=200&order_by=seq&order=asc&filters=[[\"run\",\"=\",\"run-id-1\"]]");
        assertThat(bodies.getFirst()).containsEntry("command", "signal").containsEntry("signal", "approved").containsEntry("data", Map.of("by", "ops"));
    }

    @Test
    void unknownCommandsAndSignalsWithoutANameAreRefused() {
        assertThat(run("bot", "control", "BR-1", "explode")).isNotZero();
        assertThat(run("bot", "control", "BR-1", "signal")).isNotZero();
        assertThat(calls).isEmpty();
    }

    @Test
    void inputMustBeAJsonObject() {
        assertThat(BotCommands.input(null)).isEmpty();
        assertThat(BotCommands.input("{\"a\":1}")).containsEntry("a", 1);
        assertThatThrownBy(() -> BotCommands.input("[1]")).hasMessageContaining("JSON object");
    }
}
