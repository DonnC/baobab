package com.baobab.rpa;

import com.baobab.core.automation.AutomationException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;

/** Ordinary Java 17 HTTP client, usable without Spring or Baobab runtime classes. No automatic write retries. */
public final class AutomationClient implements AutomationManager {
    private final URI base;
    private final String tenant, token;
    private final ObjectMapper mapper = new ObjectMapper();
    private final HttpClient client = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NEVER)
        .connectTimeout(Duration.ofSeconds(15)).build();
    public AutomationClient(URI base, String tenant, String token) {
        boolean local = java.util.Set.of("localhost", "127.0.0.1", "::1", "[::1]").contains(base.getHost());
        if (!("https".equals(base.getScheme()) || local && "http".equals(base.getScheme()))
                || base.getUserInfo() != null || base.getQuery() != null || base.getFragment() != null)
            throw new IllegalArgumentException("Use HTTPS or loopback HTTP without URL credentials/query");
        this.base = URI.create(base.toString().replaceAll("/+$", "")); this.tenant = tenant; this.token = token;
    }
    private Object requestAny(String path) {
        return send(path, null, new TypeReference<Object>() {});
    }
    public Map<String, Object> request(String path, Object body) {
        return send(path, body, new TypeReference<Map<String, Object>>() {});
    }
    private <T> T send(String path, Object body, TypeReference<T> type) {
        if (!path.startsWith("/api/automation/") || path.contains("..") || path.contains("\\") || path.contains("#"))
            throw new IllegalArgumentException("Use a local automation API path");
        try {
            var builder = HttpRequest.newBuilder(URI.create(base + path)).timeout(Duration.ofSeconds(60))
                .header("Authorization", "Bearer " + token).header("X-Baobab-Tenant", tenant)
                .header("X-Baobab-Automation-Protocol", "experimental-1").header("Content-Type", "application/json");
            if (body == null) builder.GET(); else builder.POST(HttpRequest.BodyPublishers.ofByteArray(mapper.writeValueAsBytes(body)));
            var response = client.send(builder.build(), HttpResponse.BodyHandlers.ofInputStream());
            try (var stream = response.body()) {
                byte[] bytes = stream.readNBytes(1_048_577);
                if (bytes.length > 1_048_576) throw new AutomationException("RESPONSE_TOO_LARGE", "Manager response exceeds 1 MiB", AutomationException.Effect.UNKNOWN);
                if (response.statusCode() < 200 || response.statusCode() >= 300)
                    throw new AutomationException("HTTP_" + response.statusCode(), "Automation manager rejected request (" + response.statusCode() + ")", AutomationException.Effect.UNKNOWN);
                return bytes.length == 0 ? mapper.convertValue(Map.of(), type) : mapper.readValue(bytes, type);
            }
        } catch (InterruptedException failure) {
            Thread.currentThread().interrupt();
            throw new AutomationException("TRANSPORT_INTERRUPTED", "Automation request interrupted; effect not inferred", AutomationException.Effect.UNKNOWN, failure);
        } catch (java.io.IOException failure) {
            throw new AutomationException("TRANSPORT_FAILURE", "Automation request failed; effect not inferred", AutomationException.Effect.UNKNOWN, failure);
        }
    }
    private String path(String runId) { return "/api/automation/runs/" + URLEncoder.encode(runId, StandardCharsets.UTF_8); }
    public String scope() { return base + "\n" + tenant; }
    public URI runUrl(String id) { return URI.create(base + "/desk/automation?run=" + URLEncoder.encode(id,StandardCharsets.UTF_8)); }
    public Map<String, Object> start(String workflow, String version, String key, Map<String, Object> input, StartOptions options) {
        var body = new java.util.LinkedHashMap<String, Object>(Map.of("workflow", workflow, "version", version, "instanceKey", key, "input", input));
        if (options.referenceType() != null) { body.put("referenceType", options.referenceType()); body.put("reference", options.reference()); }
        if (options.parentRun() != null) body.put("parentRun", options.parentRun());
        return request("/api/automation/runs", body);
    }
    public Map<String, Object> get(String id) { return request(path(id), null); }
    @SuppressWarnings("unchecked")
    public java.util.List<Map<String, Object>> bots(String search, String document) {
        var query = new StringBuilder();
        if (search != null && !search.isBlank()) query.append("search=").append(URLEncoder.encode(search, StandardCharsets.UTF_8));
        if (document != null && !document.isBlank())
            query.append(query.length() == 0 ? "" : "&").append("document=").append(URLEncoder.encode(document, StandardCharsets.UTF_8));
        Object bots = requestAny("/api/automation/bots" + (query.length() == 0 ? "" : "?" + query));
        return (java.util.List<Map<String, Object>>) bots;
    }
    public Map<String, Object> pause(String id) { return request(path(id) + "/control/PAUSE", Map.of()); }
    public Map<String, Object> resume(String id) { return request(path(id) + "/control/RUN", Map.of()); }
    public Map<String, Object> stop(String id) { return request(path(id) + "/control/STOP", Map.of()); }
    public Map<String, Object> updateData(String id, long revision, Map<String, Object> data) {
        return request(path(id) + "/data", Map.of("expectedRevision", revision, "data", data));
    }
}
