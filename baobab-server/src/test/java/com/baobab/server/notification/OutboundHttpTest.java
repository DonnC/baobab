package com.baobab.server.notification;

import com.baobab.core.exception.BaobabNotificationException;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.net.UnknownHostException;
import java.util.Arrays;
import org.apache.hc.client5.http.DnsResolver;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Outgoing calls go only to the address that was checked, and an answer can cost neither memory nor unlimited time. */
class OutboundHttpTest {
    private final AtomicInteger calls = new AtomicInteger();
    private final AtomicInteger lookups = new AtomicInteger();
    private final AtomicReference<String> host = new AtomicReference<>();
    private final BaobabNotificationProperties properties = new BaobabNotificationProperties();
    private HttpServer server;

    @BeforeEach
    void start() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.setExecutor(Executors.newCachedThreadPool(work -> { Thread t = new Thread(work); t.setDaemon(true); return t; }));
        server.createContext("/ok", exchange -> {
            calls.incrementAndGet();
            host.set(exchange.getRequestHeaders().getFirst("Host"));
            byte[] answer = exchange.getRequestBody().readAllBytes();
            exchange.getResponseHeaders().add("X-Request-Id", "req-1");
            exchange.sendResponseHeaders(200, answer.length);
            exchange.getResponseBody().write(answer);
            exchange.close();
        });
        server.createContext("/endless", exchange -> stream(exchange, new byte[64 * 1024], 0));
        server.createContext("/drip", exchange -> stream(exchange, new byte[]{'x'}, 200));
        server.createContext("/moved", exchange -> {
            exchange.getResponseHeaders().add("Location", "/ok");
            exchange.sendResponseHeaders(302, -1);
            exchange.close();
        });
        server.start();
        properties.getHttp().setTimeoutSeconds(1);
    }

    @AfterEach
    void stop() {
        server.stop(0);
    }

    @Test
    void theHostIsLookedUpOnceAndKeepsItsNameInTheRequest() {
        properties.getHttp().setAllowPrivateAddresses(true);
        OutboundHttp.Answer answer = post(http("127.0.0.1"), "/ok");
        assertThat(answer.body()).isEqualTo("{\"é\":1}");
        assertThat(answer.header("x-request-id")).isEqualTo("req-1");
        assertThat(lookups).hasValue(1);
        assertThat(host.get()).startsWith("hooks.example.org:");
    }

    @Test
    void aPrivateAddressIsNeverCalled() {
        assertThatThrownBy(() -> post(http("127.0.0.1"), "/ok")).isInstanceOf(BaobabNotificationException.class)
                .hasMessageContaining("private or local").extracting("reason").isEqualTo(BaobabNotificationException.Reason.REJECTED);
        assertThatThrownBy(() -> new OutboundHttp(properties).send("POST",
                URI.create("http://[::1]:" + server.getAddress().getPort() + "/ok"), Map.of(), "")).hasMessageContaining("private or local");
        assertThat(calls).hasValue(0);
    }

    @Test
    void onlyTheStartOfALongAnswerIsRead() {
        properties.getHttp().setAllowPrivateAddresses(true);
        Assertions.assertTimeoutPreemptively(Duration.ofSeconds(5), () ->
                assertThat(post(http("127.0.0.1"), "/endless").body()).hasSize(OutboundHttp.MAX_ANSWER_BYTES));
    }

    @Test
    void anAnswerThatTricklesInIsGivenUp() {
        properties.getHttp().setAllowPrivateAddresses(true);
        Assertions.assertTimeoutPreemptively(Duration.ofSeconds(5), () ->
                assertThatThrownBy(() -> post(http("127.0.0.1"), "/drip")).hasMessageContaining("took too long"));
    }

    @Test
    void redirectsAreNotFollowedAndReservedHeadersAreRefused() {
        properties.getHttp().setAllowPrivateAddresses(true);
        assertThatThrownBy(() -> post(http("127.0.0.1"), "/moved")).hasMessageContaining("HTTP 302");
        URI url = URI.create("http://hooks.example.org/ok");
        assertThatThrownBy(() -> http("127.0.0.1").send("POST", url, Map.of("Host", "other"), "")).hasMessageContaining("Header Host");
        assertThatThrownBy(() -> http("127.0.0.1").send("POST", url, Map.of("X-A", "a\r\nX-B: b"), "")).hasMessageContaining("Header X-A");
        assertThat(calls).hasValue(0);
    }

    private OutboundHttp.Answer post(OutboundHttp http, String path) {
        return http.send("POST", http.destination("http://hooks.example.org:" + server.getAddress().getPort() + path),
                Map.of("Content-Type", "application/json"), "{\"é\":1}");
    }

    private OutboundHttp http(String... addresses) {
        return new OutboundHttp(properties, new DnsResolver() {
            @Override public InetAddress[] resolve(String name) throws UnknownHostException {
                lookups.incrementAndGet();
                InetAddress[] found = new InetAddress[addresses.length];
                for (int i = 0; i < found.length; i++) found[i] = InetAddress.getByName(addresses[i]);
                return found;
            }
            @Override public String resolveCanonicalHostname(String name) { return name; }
        });
    }

    private static void stream(HttpExchange exchange, byte[] chunk, long pause) throws IOException {
        exchange.getRequestBody().readAllBytes();
        exchange.sendResponseHeaders(200, 0);
        Arrays.fill(chunk, (byte) 'x');
        try (var out = exchange.getResponseBody()) {
            while (true) {
                out.write(chunk);
                out.flush();
                if (pause > 0) Thread.sleep(pause);
            }
        } catch (InterruptedException stopped) {
            Thread.currentThread().interrupt();
        }
    }

    @Test
    void mailServersFollowTheSameAddressRule() {
        assertThatThrownBy(() -> new OutboundHttp(properties).requirePublicHost("127.0.0.1")).hasMessageContaining("private or local");
        assertThatThrownBy(() -> new OutboundHttp(properties).requirePublicHost("::1")).hasMessageContaining("private or local");
        properties.getHttp().setAllowPrivateAddresses(true);
        new OutboundHttp(properties).requirePublicHost("127.0.0.1");
    }
}
