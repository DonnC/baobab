package com.baobab.server.auth;

import com.baobab.core.security.BaobabAuthenticationRequest;
import tools.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.AuthenticationServiceException;
import org.springframework.security.authentication.BadCredentialsException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import static org.junit.jupiter.api.Assertions.*;

class RemoteApiAuthenticationTest {
    @Test void sendsCredentialsAndAcceptsUniformIdentityFromApi() throws Exception {
        ObjectMapper mapper = tools.jackson.databind.json.JsonMapper.builderWithJackson2Defaults().build();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/login", exchange -> {
            var body = mapper.readTree(exchange.getRequestBody());
            boolean oversized = "oversized".equals(body.get("password").asString(""));
            int status = oversized || " password ".equals(body.get("password").asString("")) ? 200 : 401;
            byte[] response = (status == 200
                    ? "{\"id\":\"remote-123\",\"username\":\"alice\",\"tenantId\":\"tenant-alpha\",\"roles\":[\"Developer\"],\"metadata\":{\"department\":\"Operations\"}}"
                    : "{\"error\":\"secret must never be forwarded\"}").getBytes(StandardCharsets.UTF_8);
            if (oversized) response = new byte[65537];
            exchange.sendResponseHeaders(status, response.length);
            exchange.getResponseBody().write(response); exchange.close();
        });
        server.start();
        try {
            var provider = new RemoteApiBaobabAuthenticationProvider("http://127.0.0.1:" + server.getAddress().getPort() + "/login", mapper, true);
            var user = provider.authenticate(new BaobabAuthenticationRequest("tenant-alpha", "alice", " password "));
            assertEquals("remote-123", user.id()); assertEquals("Operations", user.metadata().get("department"));
            var exception = assertThrows(BadCredentialsException.class, () -> provider.authenticate(
                    new BaobabAuthenticationRequest("tenant-alpha", "alice", "wrong")));
            assertFalse(exception.getMessage().contains("secret"));
            assertThrows(AuthenticationServiceException.class, () -> provider.authenticate(
                    new BaobabAuthenticationRequest("tenant-alpha", "alice", "oversized")));
        } finally { server.stop(0); }
    }
    @Test void insecureRemoteUrlsAreRejected() {
        assertThrows(IllegalArgumentException.class, () -> new RemoteApiBaobabAuthenticationProvider("http://example.org/login", tools.jackson.databind.json.JsonMapper.builderWithJackson2Defaults().build(), true));
        assertThrows(IllegalArgumentException.class, () -> new RemoteApiBaobabAuthenticationProvider("http://127.0.0.1/login", tools.jackson.databind.json.JsonMapper.builderWithJackson2Defaults().build(), false));
    }
}
