package com.baobab.server.auth;

import com.baobab.core.security.*;
import tools.jackson.databind.ObjectMapper;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.AuthenticationServiceException;
import org.springframework.boot.http.client.ClientHttpRequestFactoryBuilder;
import org.springframework.boot.http.client.HttpClientSettings;
import org.springframework.boot.http.client.HttpRedirects;
import org.springframework.http.client.ClientHttpRequestFactory;
import com.baobab.server.http.BoundedHttp;

import java.net.URI;
import java.time.Duration;
import java.util.Map;
import java.util.Set;

/** Optional exact-contract HTTP adapter. Replace the provider bean for arbitrary API response shapes. */
public class RemoteApiBaobabAuthenticationProvider implements BaobabAuthenticationProvider {
    private static final Duration LIMIT = Duration.ofSeconds(10);
    private static final int MAX_ANSWER_BYTES = 65536;
    private final URI endpoint;
    private final ObjectMapper mapper;
    private final ClientHttpRequestFactory client = ClientHttpRequestFactoryBuilder.detect().build(HttpClientSettings.defaults()
            .withTimeouts(Duration.ofSeconds(5), LIMIT).withRedirects(HttpRedirects.DONT_FOLLOW));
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
            BoundedHttp.Answer response = BoundedHttp.exchange(client, "POST", endpoint,
                    Map.of("Content-Type", "application/json", "Accept", "application/json"),
                    mapper.writeValueAsBytes(credentials), MAX_ANSWER_BYTES + 1, LIMIT);
            if (response.status() == 401 || response.status() == 403) throw new BadCredentialsException("Invalid credentials");
            if (response.status() != 200 || response.body().length > MAX_ANSWER_BYTES) throw new AuthenticationServiceException("Authentication API unavailable");
            return mapper.readValue(response.body(), BaobabAuthenticatedUser.class);
        } catch (BadCredentialsException | AuthenticationServiceException exception) { throw exception; }
        catch (Exception exception) {
            // No upstream response, URL, password or credential-bearing cause in public errors.
            throw new AuthenticationServiceException("Authentication API unavailable");
        }
    }
}
