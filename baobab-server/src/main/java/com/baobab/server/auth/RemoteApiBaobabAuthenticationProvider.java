package com.baobab.server.auth;

import com.baobab.core.security.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.AuthenticationServiceException;
import java.net.URI;
import java.net.http.*;
import java.time.Duration;
import java.util.Set;
import java.util.List;
import java.nio.ByteBuffer;
import java.io.ByteArrayOutputStream;
import java.util.concurrent.*;

/** Optional exact-contract HTTP adapter. Replace the provider bean for arbitrary API response shapes. */
public class RemoteApiBaobabAuthenticationProvider implements BaobabAuthenticationProvider {
    private final URI endpoint;
    private final ObjectMapper mapper;
    private final HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5))
            .followRedirects(HttpClient.Redirect.NEVER).build();
    public RemoteApiBaobabAuthenticationProvider(String url, ObjectMapper mapper, boolean allowLoopbackHttp) {
        this.endpoint = URI.create(url); this.mapper = mapper;
        boolean local = Set.of("localhost", "127.0.0.1", "[::1]").contains(String.valueOf(endpoint.getHost()));
        if (endpoint.getHost() == null || endpoint.getUserInfo() != null || endpoint.getFragment() != null
                || !("https".equals(endpoint.getScheme()) || (allowLoopbackHttp && local && "http".equals(endpoint.getScheme())))) {
            throw new IllegalArgumentException("Authentication API requires HTTPS; HTTP is only opt-in for loopback tests");
        }
    }
    @Override public String source() { return "http"; }
    @Override public BaobabAuthenticatedUser authenticate(BaobabAuthenticationRequest credentials) {
        try {
            HttpRequest request = HttpRequest.newBuilder(endpoint).timeout(Duration.ofSeconds(10))
                    .header("Content-Type", "application/json").header("Accept", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofByteArray(mapper.writeValueAsBytes(credentials))).build();
            var pending = client.sendAsync(request, info -> new LimitedBodySubscriber());
            HttpResponse<byte[]> response;
            try { response = pending.get(10, TimeUnit.SECONDS); }
            catch (TimeoutException | InterruptedException exception) { pending.cancel(true); throw exception; }
            if (response.statusCode() == 401 || response.statusCode() == 403) throw new BadCredentialsException("Invalid credentials");
            if (response.statusCode() != 200) throw new AuthenticationServiceException("Authentication API unavailable");
            return mapper.readValue(response.body(), BaobabAuthenticatedUser.class);
        } catch (BadCredentialsException | AuthenticationServiceException exception) { throw exception; }
        catch (InterruptedException exception) {
            Thread.currentThread().interrupt(); throw new AuthenticationServiceException("Authentication API interrupted");
        } catch (Exception exception) {
            // No upstream response, URL, password or credential-bearing cause in public errors.
            throw new AuthenticationServiceException("Authentication API unavailable");
        }
    }

    private static final class LimitedBodySubscriber implements HttpResponse.BodySubscriber<byte[]> {
        private final CompletableFuture<byte[]> body = new CompletableFuture<>();
        private final ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        private Flow.Subscription subscription;
        @Override public CompletionStage<byte[]> getBody() { return body; }
        @Override public void onSubscribe(Flow.Subscription subscription) {
            this.subscription = subscription; subscription.request(1);
        }
        @Override public void onNext(List<ByteBuffer> buffers) {
            for (ByteBuffer buffer : buffers) {
                if (bytes.size() + buffer.remaining() > 65536) {
                    subscription.cancel(); body.completeExceptionally(new AuthenticationServiceException("Authentication response exceeds limit"));
                    return;
                }
                byte[] chunk = new byte[buffer.remaining()]; buffer.get(chunk); bytes.writeBytes(chunk);
            }
            subscription.request(1);
        }
        @Override public void onError(Throwable throwable) { body.completeExceptionally(throwable); }
        @Override public void onComplete() { body.complete(bytes.toByteArray()); }
    }
}
