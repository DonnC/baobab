package com.baobab.core.automation;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.util.List;
import java.util.Map;
import java.util.Set;

/** Runtime-independent immutable sequential workflow contract. */
public record AutomationDefinition(String name, String version, String start, Map<String, Node> nodes, Set<String> ends,
                                   @JsonInclude(JsonInclude.Include.NON_EMPTY) Set<String> startRoles,
                                   @JsonInclude(JsonInclude.Include.NON_EMPTY) String title,
                                   @JsonInclude(JsonInclude.Include.NON_EMPTY) String description,
                                   @JsonInclude(JsonInclude.Include.NON_EMPTY) Set<String> documents,
                                   @JsonInclude(JsonInclude.Include.NON_EMPTY) List<Trigger> triggers) {
    /** A workflow only operators may start, unless runs reference a document the user can write. */
    public AutomationDefinition(String name, String version, String start, Map<String, Node> nodes, Set<String> ends) {
        this(name, version, start, nodes, ends, Set.of());
    }
    public AutomationDefinition(String name, String version, String start, Map<String, Node> nodes, Set<String> ends, Set<String> startRoles) {
        this(name, version, start, nodes, ends, startRoles, null, null, Set.of(), List.of());
    }

    /**
     * Starts runs without anyone asking. Every run a trigger starts refers to the document that caused it.
     * <ul>
     *   <li>{@code on = "document"}: when a {@code document} is saved ({@code events}: insert, update) and its fields
     *       come to equal {@code when}. An update that already matched before does not start another run.</li>
     *   <li>{@code on = "poll"}: every {@code everySeconds}, one run per {@code document} matching {@code when}, up to
     *       {@code limit} a pass, again only after the document changes.</li>
     * </ul>
     * Messages, webhooks and other sources use an ingress adapter instead.
     */
    public record Trigger(String on, String document, @JsonInclude(JsonInclude.Include.NON_EMPTY) Set<String> events,
                          @JsonInclude(JsonInclude.Include.NON_EMPTY) Map<String, String> when,
                          @JsonInclude(JsonInclude.Include.NON_DEFAULT) long everySeconds,
                          @JsonInclude(JsonInclude.Include.NON_DEFAULT) int limit,
                          @JsonInclude(JsonInclude.Include.NON_EMPTY) String tenant) {
        public Trigger {
            if (!Set.of("document", "poll").contains(on))
                throw new IllegalArgumentException("A trigger is on \"document\" or \"poll\"");
            if (document == null || !document.matches("[A-Za-z][A-Za-z0-9_]{0,139}"))
                throw new IllegalArgumentException("A trigger names the document type it watches");
            events = events == null || events.isEmpty() ? (on.equals("document") ? Set.of("insert", "update") : Set.of())
                    : java.util.Collections.unmodifiableSortedSet(new java.util.TreeSet<>(events));
            if (!Set.of("insert", "update").containsAll(events)) throw new IllegalArgumentException("Trigger events are insert and update");
            when = when == null ? Map.of() : java.util.Collections.unmodifiableSortedMap(new java.util.TreeMap<>(when));
            if (on.equals("poll") && (everySeconds < 1 || everySeconds > 86_400))
                throw new IllegalArgumentException("A poll runs every 1 to 86400 seconds");
            if (on.equals("poll")) limit = limit < 1 ? 100 : Math.min(limit, 1000);
            tenant = tenant == null || tenant.isBlank() ? null : tenant;
        }
    }
    public record Options(Set<String> requirements, Set<String> requiredOutput, int retries, long retryDelaySeconds,
                          @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL) String resourceKeyInput) {
        public Options(Set<String> requirements, Set<String> requiredOutput, int retries, long retryDelaySeconds) {
            this(requirements,requiredOutput,retries,retryDelaySeconds,null);
        }
        public Options {
            requirements = requirements == null ? Set.of() : java.util.Collections.unmodifiableSortedSet(new java.util.TreeSet<>(requirements));
            requiredOutput = requiredOutput == null ? Set.of() : java.util.Collections.unmodifiableSortedSet(new java.util.TreeSet<>(requiredOutput));
            if (retries < 0 || retries > 20 || retryDelaySeconds < 0 || retryDelaySeconds > 86400)
                throw new IllegalArgumentException("Invalid retry budget");
            if (resourceKeyInput != null && !resourceKeyInput.matches("[a-zA-Z_][a-zA-Z0-9_]{0,99}"))
                throw new AutomationValidationException("INVALID_RESOURCE_BINDING","Resource binding must name one top-level input field");
        }
        public static Options defaults() { return new Options(Set.of(), Set.of(), 0, 0); }
    }
    public record Node(String implementation, Map<String, String> outcomes, String resource, Options options) {
        public Node(String implementation, Map<String, String> outcomes) { this(implementation, outcomes, null); }
        public Node(String implementation, Map<String, String> outcomes, String resource) { this(implementation, outcomes, resource, Options.defaults()); }
        public Node {
            if (implementation == null || implementation.isBlank() || outcomes == null || outcomes.isEmpty())
                throw new IllegalArgumentException("An action needs a pinned implementation and outcome routes");
            outcomes = Map.copyOf(outcomes);
            options = options == null ? Options.defaults() : options;
        }
    }
    public AutomationDefinition {
        if (name == null || !name.matches("[a-zA-Z0-9_.-]{1,120}") || version == null || version.isBlank()
                || nodes == null || nodes.isEmpty() || ends == null || ends.isEmpty())
            throw new IllegalArgumentException("Invalid automation definition");
        nodes = Map.copyOf(nodes); ends = java.util.Collections.unmodifiableSortedSet(new java.util.TreeSet<>(ends));
        // Roles that may start runs without a reference document; empty means operators only.
        startRoles = startRoles == null ? Set.of() : java.util.Collections.unmodifiableSortedSet(new java.util.TreeSet<>(startRoles));
        // The document types this bot works on, so people and other bots can find it from those records.
        documents = documents == null ? Set.of() : java.util.Collections.unmodifiableSortedSet(new java.util.TreeSet<>(documents));
        triggers = triggers == null ? List.of() : List.copyOf(triggers);
        title = title == null || title.isBlank() ? null : title.strip();
        description = description == null || description.isBlank() ? null : description.strip();
        if (title != null && title.length() > 140 || description != null && description.length() > 1000)
            throw new IllegalArgumentException("Title or description too long");
        if (!nodes.containsKey(start) || nodes.keySet().stream().anyMatch(ends::contains))
            throw new IllegalArgumentException("Invalid start or overlapping terminal node");
        for (Node node : nodes.values()) for (String destination : node.outcomes.values())
            if (!nodes.containsKey(destination) && !ends.contains(destination))
                throw new IllegalArgumentException("Unknown transition destination: " + destination);
    }
}
