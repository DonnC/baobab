package com.baobab.rpa;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.baobab.core.automation.AutomationException;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;

/** The request limit covers the whole answer: a manager that sends headers and then stalls is given up on in time. */
class ResponseDeadlineTest {

    @Test
    void aStalledBodyEndsAtTheLimitWithTheEffectUnknown() throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        CountDownLatch release = new CountDownLatch(1);
        server.createContext("/api/document/AutomationRun/stalled", exchange -> {
            exchange.sendResponseHeaders(200, 0);
            var stream = exchange.getResponseBody();
            stream.write('{');
            stream.flush();
            try {
                release.await(30, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } finally {
                try { stream.close(); } catch (IOException ignored) { }
            }
        });
        server.start();
        try {
            var client = new AutomationClient(URI.create("http://127.0.0.1:" + server.getAddress().getPort()), "t", "x", Duration.ofSeconds(1));
            long start = System.nanoTime();
            AutomationException failure = assertThrows(AutomationException.class, () -> client.get("stalled"));
            long took = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
            assertEquals("TRANSPORT_TIMEOUT", failure.code());
            assertEquals(AutomationException.Effect.UNKNOWN, failure.effect());
            assertTrue(took < 5_000, "gave up after " + took + " ms");
        } finally {
            release.countDown();
            server.stop(0);
        }
    }
}
