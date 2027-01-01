package com.baobab.rpa;

import com.baobab.core.automation.AutomationException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.*;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Flow;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.stream.Stream;

/** Ordinary Java 17 HTTP client, usable without Spring or Baobab runtime classes. No automatic write retries. */
public final class AutomationClient implements AutomationManager {
    private final URI base;
    private final String tenant, token;
    private final ObjectMapper mapper = new ObjectMapper();
    private final HttpClient client = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NEVER)
        .connectTimeout(Duration.ofSeconds(15)).build();
    public AutomationClient(URI base, String tenant, String token) {
        boolean local = Set.of("localhost", "127.0.0.1", "::1", "[::1]").contains(base.getHost());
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
        if (!(path.startsWith("/api/automation/") || path.startsWith("/api/document/AutomationRun") || path.startsWith("/api/document/AutomationBot"))
                || path.contains("..") || path.contains("\\") || path.contains("#"))
            throw new IllegalArgumentException("Use a local automation API path");
        try {
            var builder = HttpRequest.newBuilder(URI.create(base + path)).timeout(requestLimit)
                .header("Authorization", "Bearer " + token).header("X-Baobab-Tenant", tenant)
                .header("X-Baobab-Automation-Protocol", "experimental-1").header("Content-Type", "application/json");
            if (body == null) builder.GET(); else builder.POST(HttpRequest.BodyPublishers.ofByteArray(mapper.writeValueAsBytes(body)));
            // The whole exchange, headers and body, gets the 60 seconds: a manager that sends headers and then stalls
            // is cancelled at the deadline rather than holding the worker.
            var exchange = client.sendAsync(builder.build(), info -> new LimitedBody(MAX_RESPONSE));
            HttpResponse<byte[]> response;
            try {
                response = exchange.get(requestLimit.toMillis(), TimeUnit.MILLISECONDS);
            } catch (TimeoutException late) {
                exchange.cancel(true);
                throw new AutomationException("TRANSPORT_TIMEOUT", "Automation manager did not answer in full within " + requestLimit.toSeconds() + " s; effect not inferred", AutomationException.Effect.UNKNOWN, late);
            } catch (ExecutionException failed) {
                if (failed.getCause() instanceof TooLarge) throw new AutomationException("RESPONSE_TOO_LARGE", "Manager response exceeds 1 MiB", AutomationException.Effect.UNKNOWN);
                if (failed.getCause() instanceof IOException io) throw io;
                throw new AutomationException("TRANSPORT_FAILURE", "Automation request failed; effect not inferred", AutomationException.Effect.UNKNOWN, failed.getCause());
            }
            byte[] bytes = response.body();
            if (response.statusCode() < 200 || response.statusCode() >= 300)
                throw new AutomationException("HTTP_" + response.statusCode(), "Automation manager rejected request (" + response.statusCode() + ")", AutomationException.Effect.UNKNOWN);
            return bytes.length == 0 ? mapper.convertValue(Map.of(), type) : mapper.readValue(bytes, type);
        } catch (InterruptedException failure) {
            Thread.currentThread().interrupt();
            throw new AutomationException("TRANSPORT_INTERRUPTED", "Automation request interrupted; effect not inferred", AutomationException.Effect.UNKNOWN, failure);
        } catch (IOException failure) {
            throw new AutomationException("TRANSPORT_FAILURE", "Automation request failed; effect not inferred", AutomationException.Effect.UNKNOWN, failure);
        }
    }
    private static final Duration REQUEST_LIMIT = Duration.ofSeconds(60);
    private Duration requestLimit = REQUEST_LIMIT;

    /** For tests: a shorter limit for the whole exchange. */
    AutomationClient(URI base, String tenant, String token, Duration requestLimit) {
        this(base, tenant, token);
        this.requestLimit = requestLimit;
    }
    private static final int MAX_RESPONSE = 1_048_576;

    private static final class TooLarge extends RuntimeException {
        TooLarge() { super("response over the limit", null, false, false); }
    }

    /** Collects a response body up to {@code limit} bytes and gives up, cancelling the exchange, past it. */
    private static final class LimitedBody implements HttpResponse.BodySubscriber<byte[]> {
        private final CompletableFuture<byte[]> body = new CompletableFuture<>();
        private final ByteArrayOutputStream out = new ByteArrayOutputStream();
        private final int limit;
        private Flow.Subscription subscription;

        LimitedBody(int limit) { this.limit = limit; }

        @Override public CompletionStage<byte[]> getBody() { return body; }
        @Override public void onSubscribe(Flow.Subscription subscription) {
            this.subscription = subscription;
            subscription.request(Long.MAX_VALUE);
        }
        @Override public void onNext(List<ByteBuffer> buffers) {
            if (body.isDone()) return;
            for (ByteBuffer buffer : buffers) {
                if (out.size() + buffer.remaining() > limit) {
                    subscription.cancel();
                    body.completeExceptionally(new TooLarge());
                    return;
                }
                byte[] chunk = new byte[buffer.remaining()];
                buffer.get(chunk);
                out.write(chunk, 0, chunk.length);
            }
        }
        @Override public void onError(Throwable failure) { body.completeExceptionally(failure); }
        @Override public void onComplete() { body.complete(out.toByteArray()); }
    }

    private String path(String runId) { return "/api/automation/runs/" + URLEncoder.encode(runId, StandardCharsets.UTF_8); }
    private Map<String, Object> command(String runId, Map<String, Object> body) { return request(path(runId) + "/commands", body); }
    private static final Set<String> JSON_FIELDS = Set.of("input", "data", "outputs", "checkpoint", "definition", "history", "attempts", "evidence", "deliveries");
    public String scope() { return base + "\n" + tenant; }
    public URI runUrl(String id) { return URI.create(base + "/desk/automation?run=" + URLEncoder.encode(id,StandardCharsets.UTF_8)); }
    public Map<String, Object> start(String workflow, String version, String key, Map<String, Object> input, StartOptions options) {
        var body = new LinkedHashMap<String, Object>();
        body.put("workflow", workflow);
        // No version: the server starts the latest.
        if (version != null) body.put("version", version);
        if (key != null) body.put("instanceKey", key);
        body.put("input", input == null ? Map.of() : input);
        if (options.referenceType() != null) { body.put("referenceType", options.referenceType()); body.put("reference", options.reference()); }
        if (options.parentRun() != null) body.put("parentRun", options.parentRun());
        return request("/api/automation/runs", body);
    }
    /** The run as the AutomationRun document, with its JSON fields (input, data, outputs, checkpoint...) read back into maps. */
    @SuppressWarnings("unchecked")
    public Map<String, Object> get(String id) {
        var run = new LinkedHashMap<String, Object>(request("/api/document/AutomationRun/" + URLEncoder.encode(id, StandardCharsets.UTF_8), null));
        run.putIfAbsent("id", run.get("name"));
        for (String field : JSON_FIELDS) {
            if (run.get(field) instanceof String text && !text.isBlank()) {
                try { run.put(field, mapper.readValue(text, Object.class)); }
                catch (Exception unreadable) { throw new IllegalStateException("Run field " + field + " is not JSON", unreadable); }
            } else if (run.get(field) == null) run.remove(field);
        }
        return run;
    }
    @SuppressWarnings("unchecked")
    public List<Map<String, Object>> bots(String search, String document) {
        // A site has a bounded number of bots; read them as documents and match here.
        var bots = (List<Map<String, Object>>) requestAny("/api/document/AutomationBot?limit=200");
        String text = search == null ? "" : search.toLowerCase(Locale.ROOT);
        return bots.stream().filter(bot -> text.isBlank() || Stream.of("workflow", "title", "description", "app")
                        .map(bot::get).anyMatch(value -> value != null && value.toString().toLowerCase(Locale.ROOT).contains(text)))
                .filter(bot -> document == null || document.isBlank() || Arrays.stream(String.valueOf(bot.getOrDefault("documents", "")).split(",\\s*"))
                        .anyMatch(document::equals))
                .toList();
    }
    /** Unfinished states, one small read each: exact, and cheap however many finished runs the bot has. */
    private static final List<String> UNFINISHED = List.of("READY", "RUNNING", "QUIESCING", "WAITING", "BLOCKED", "PAUSED", "RECONCILING");
    public boolean busy(String workflow) {
        String bot = URLEncoder.encode(workflow, StandardCharsets.UTF_8);
        return UNFINISHED.stream().anyMatch(state ->
                !((List<?>) requestAny("/api/document/AutomationRun?limit=1&workflow=" + bot + "&state=" + state)).isEmpty());
    }
    public Map<String, Object> pause(String id) { return command(id, Map.of("command", "pause")); }
    public Map<String, Object> resume(String id) { return command(id, Map.of("command", "resume")); }
    public Map<String, Object> stop(String id) { return command(id, Map.of("command", "stop")); }
    public Map<String, Object> updateData(String id, long revision, Map<String, Object> data) {
        return command(id, Map.of("command", "data", "expectedRevision", revision, "data", data));
    }
}
