package com.baobab.core.automation;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.time.Instant;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** JSON result contract shared by native and independently hosted workers. */
public record StepResult(String status, String code, Map<String, Object> output,
                         String eventKey, String wakeAt, String effect, Map<String, Object> checkpoint,
                         @JsonInclude(JsonInclude.Include.NON_EMPTY) List<DeliveryIntent> intents) {
    public StepResult(String status, String code, Map<String, Object> output, String eventKey, String wakeAt, String effect, Map<String, Object> checkpoint) {
        this(status, code, output, eventKey, wakeAt, effect, checkpoint, List.of());
    }
    public StepResult {
        if (status == null || effect == null
                || !Set.of("completed", "waiting", "failed", "outcome_unknown").contains(status)
                || !Set.of("none", "confirmed", "unknown").contains(effect))
            throw new IllegalArgumentException("Invalid result status or effect certainty");
        output = output == null ? Map.of() : Collections.unmodifiableMap(new LinkedHashMap<>(output));
        checkpoint = checkpoint == null ? Map.of() : Collections.unmodifiableMap(new LinkedHashMap<>(checkpoint));
        intents = intents == null ? List.of() : List.copyOf(intents);
        if (!status.equals("completed") && !intents.isEmpty()) throw new IllegalArgumentException("Only completed effects can create delivery intents");
        if (status.equals("waiting") && ((eventKey == null) == (wakeAt == null)))
            throw new IllegalArgumentException("A wait needs exactly one event key or timer");
        if (wakeAt != null) Instant.parse(wakeAt);
        if ((status.equals("completed") || status.equals("failed")) && (code == null || code.isBlank()))
            throw new IllegalArgumentException("Result code required");
    }
    public static StepResult completed(String code, Map<String, Object> output) {
        return new StepResult("completed", code, output, null, null, "confirmed", Map.of());
    }
    public static StepResult waitFor(String key, String at) {
        return new StepResult("waiting", null, Map.of(), key, at, "none", Map.of());
    }
    public static StepResult failed(String code, String effect) {
        return new StepResult("failed", code, Map.of(), null, null, effect, Map.of());
    }
}
