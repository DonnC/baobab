package com.baobab.core.automation;

import java.util.Map;
import java.util.Set;

/** Runtime-independent immutable sequential workflow contract. */
public record AutomationDefinition(String name, String version, String start, Map<String, Node> nodes, Set<String> ends) {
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
        if (!nodes.containsKey(start) || nodes.keySet().stream().anyMatch(ends::contains))
            throw new IllegalArgumentException("Invalid start or overlapping terminal node");
        for (Node node : nodes.values()) for (String destination : node.outcomes.values())
            if (!nodes.containsKey(destination) && !ends.contains(destination))
                throw new IllegalArgumentException("Unknown transition destination: " + destination);
    }
}
