package com.baobab.server.http;

import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.client.ClientHttpRequest;
import org.springframework.http.client.ClientHttpRequestFactory;
import org.springframework.http.client.ClientHttpResponse;

import java.io.IOException;
import java.io.InterruptedIOException;
import java.net.URI;
import java.net.http.HttpTimeoutException;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * One HTTP exchange with a limit on its whole duration and on how much of the answer is read. Read timeouts alone do
 * not stop a server that sends a byte now and then.
 */
public final class BoundedHttp {

    private BoundedHttp() {
    }

    /** The status, headers by lower-case name, and the start of the body. */
    public record Answer(int status, Map<String, String> headers, byte[] body) {
        public String text() {
            String type = headers.get("content-type");
            Charset charset = null;
            try {
                charset = type == null ? null : MediaType.parseMediaType(type).getCharset();
            } catch (IllegalArgumentException unreadable) {
                // A malformed Content-Type does not make the answer unusable.
            }
            return new String(body, charset == null ? StandardCharsets.UTF_8 : charset);
        }
    }

    public static Answer exchange(ClientHttpRequestFactory factory, String method, URI url, Map<String, String> headers,
                                  byte[] body, int maxBytes, Duration limit) throws IOException {
        CompletableFuture<Answer> answer = new CompletableFuture<>();
        // Interrupting a virtual thread closes the socket it waits on, so giving up also ends the connection.
        Thread worker = Thread.ofVirtual().name("baobab-http").start(() -> {
            try {
                ClientHttpRequest request = factory.createRequest(url, HttpMethod.valueOf(method));
                headers.forEach(request.getHeaders()::set);
                if (body.length > 0) request.getBody().write(body);
                try (ClientHttpResponse response = request.execute()) {
                    Map<String, String> received = new HashMap<>();
                    response.getHeaders().forEach((name, values) -> {
                        if (!values.isEmpty()) received.putIfAbsent(name.toLowerCase(Locale.ROOT), values.get(0));
                    });
                    answer.complete(new Answer(response.getStatusCode().value(), received, response.getBody().readNBytes(maxBytes)));
                }
            } catch (Throwable failure) {
                answer.completeExceptionally(failure);
            }
        });
        try {
            return answer.get(limit.toMillis(), TimeUnit.MILLISECONDS);
        } catch (TimeoutException late) {
            throw new HttpTimeoutException("No complete answer within " + limit.toSeconds() + " seconds");
        } catch (InterruptedException stopped) {
            Thread.currentThread().interrupt();
            throw new InterruptedIOException("Interrupted while waiting for an answer");
        } catch (ExecutionException failure) {
            if (failure.getCause() instanceof IOException unreachable) throw unreachable;
            if (failure.getCause() instanceof RuntimeException refused) throw refused;
            throw new IOException(failure.getCause());
        } finally {
            // Also drops what is left of a longer answer, instead of reading it to the end.
            worker.interrupt();
        }
    }
}
