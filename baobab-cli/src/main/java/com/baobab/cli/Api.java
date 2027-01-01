package com.baobab.cli;

import com.baobab.core.exception.BaobabConfigurationException;
import com.baobab.core.exception.BaobabValidationException;
import com.baobab.core.utils.BaobabJsonUtils;
import java.util.List;
import picocli.CommandLine.Option;

import java.io.IOException;
import java.net.ConnectException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;

/**
 * Calls a running Baobab's REST API. With {@code BAOBAB_TOKEN} set it signs in with that token; otherwise it talks to
 * the local development server, which trusts the actor it is told, as Desk's demo sign-ins do.
 */
final class Api {

    /** The options every command that talks to a running Baobab takes; each has an environment variable too. */
    static final class Target {
        @Option(names = "--url", defaultValue = "${env:BAOBAB_URL:-http://127.0.0.1:8080}",
                description = "The running Baobab (default: ${DEFAULT-VALUE}, or BAOBAB_URL).")
        String url;

        @Option(names = "--tenant", defaultValue = "${env:BAOBAB_TENANT:-default}",
                description = "The workspace inside Baobab (default: ${DEFAULT-VALUE}, or BAOBAB_TENANT).")
        String tenant;

        @Option(names = "--user", defaultValue = "developer@baobab.local",
                description = "Who acts on a local development server (default: ${DEFAULT-VALUE}). Set BAOBAB_TOKEN for any other server.")
        String user;
    }

    /** The server has nothing at that address. */
    static final class NotFound extends BaobabValidationException {
        NotFound(String message) {
            super(message);
        }
    }

    private final URI base;
    private final Target target;
    private final String token = System.getenv("BAOBAB_TOKEN");
    private final HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();

    Api(Target target) {
        this.target = target;
        URI uri = URI.create(target.url.replaceAll("/+$", ""));
        boolean loopback = "127.0.0.1".equals(uri.getHost()) || "localhost".equals(uri.getHost()) || "[::1]".equals(uri.getHost());
        if (!"https".equals(uri.getScheme()) && !("http".equals(uri.getScheme()) && loopback)) {
            throw new BaobabValidationException("Use https, or http only for a Baobab on this machine.");
        }
        if (uri.getUserInfo() != null || uri.getQuery() != null) throw new BaobabValidationException("Give --url as an address only, such as https://erp.example.com.");
        if ((token == null || token.isBlank()) && !loopback) {
            throw new BaobabValidationException("Set BAOBAB_TOKEN to an access token for " + uri.getHost() + ".");
        }
        this.base = uri;
    }

    Object get(String path) {
        return send("GET", path, null);
    }

    Object put(String path, Object body) {
        return send("PUT", path, body);
    }

    Object post(String path, Object body) {
        return send("POST", path, body);
    }

    static String encode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8).replace("+", "%20");
    }

    private Object send(String method, String path, Object body) {
        HttpRequest.Builder request = HttpRequest.newBuilder(base.resolve(base.getPath() + path)).timeout(Duration.ofSeconds(60))
                .header("X-Baobab-Tenant", target.tenant).header("Accept", "application/json")
                .method(method, body == null ? HttpRequest.BodyPublishers.noBody()
                        : HttpRequest.BodyPublishers.ofString(BaobabJsonUtils.toJson(body)));
        if (body != null) request.header("Content-Type", "application/json");
        // The automation API is experimental and asks callers to name the protocol they speak.
        if (path.startsWith("/api/automation/")) request.header("X-Baobab-Automation-Protocol", "experimental-1");
        if (token != null && !token.isBlank()) request.header("Authorization", "Bearer " + token);
        else request.header("X-Baobab-Actor", target.user);
        HttpResponse<String> answer;
        try {
            answer = client.send(request.build(), HttpResponse.BodyHandlers.ofString());
        } catch (ConnectException down) {
            throw new BaobabConfigurationException("Baobab is not running at " + base + ". Start it with: baobab up");
        } catch (IOException error) {
            throw new BaobabConfigurationException("Cannot reach Baobab at " + base + ": " + error.getMessage(), error);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new BaobabConfigurationException("Stopped.");
        }
        String text = answer.body();
        if (answer.statusCode() == 404) throw new NotFound(detail(text, "Not found: " + path));
        if (answer.statusCode() == 401 || answer.statusCode() == 403) {
            throw new BaobabValidationException(detail(text, "Not allowed") + (token == null ? " Set BAOBAB_TOKEN to an access token with the right permissions." : ""));
        }
        if (answer.statusCode() >= 400) throw new BaobabValidationException(detail(text, "Baobab answered " + answer.statusCode()));
        if (text == null || text.isBlank()) return null;
        return text.strip().startsWith("[") ? BaobabJsonUtils.fromJson(text, List.class) : BaobabJsonUtils.toMap(text);
    }

    private static String detail(String body, String fallback) {
        try {
            Map<String, Object> problem = BaobabJsonUtils.toMap(body);
            Object detail = problem.getOrDefault("detail", problem.get("message"));
            return detail == null ? fallback : detail.toString();
        } catch (RuntimeException notJson) {
            return fallback;
        }
    }
}
