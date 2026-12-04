package com.baobab.core.automation;

import java.util.Map;

/** JSON result contract shared by native and independently hosted workers. */
public record StepResult(String status, String code, Map<String, Object> output,
                         String eventKey, String wakeAt, String effect, Map<String, Object> checkpoint,
                         @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_EMPTY) java.util.List<DeliveryIntent> intents) {
    public StepResult(String status, String code, Map<String, Object> output, String eventKey, String wakeAt, String effect, Map<String, Object> checkpoint) {
        this(status, code, output, eventKey, wakeAt, effect, checkpoint, java.util.List.of());
    }
    public StepResult {
        if (status == null || effect == null
                || !java.util.Set.of("completed", "waiting", "failed", "outcome_unknown").contains(status)
                || !java.util.Set.of("none", "confirmed", "unknown").contains(effect))
            throw new IllegalArgumentException("Invalid result status or effect certainty");
        output = output == null ? Map.of() : java.util.Collections.unmodifiableMap(new java.util.LinkedHashMap<>(output));
        checkpoint = checkpoint == null ? Map.of() : java.util.Collections.unmodifiableMap(new java.util.LinkedHashMap<>(checkpoint));
        intents = intents == null ? java.util.List.of() : java.util.List.copyOf(intents);
        if (!status.equals("completed") && !intents.isEmpty()) throw new IllegalArgumentException("Only completed effects can create delivery intents");
        if (status.equals("waiting") && ((eventKey == null) == (wakeAt == null)))
            throw new IllegalArgumentException("A wait needs exactly one event key or timer");
        if (wakeAt != null) java.time.Instant.parse(wakeAt);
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
