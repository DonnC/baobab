package com.baobab.core.module;

import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Which installed apps are turned off right now, for the framework to leave them alone while they stay loaded: their
 * documents and modules refuse everyone, their hooks, jobs, schedules and assistant tools don't run and their REST
 * answers that the app is off. The server keeps it current: at start, at once when an app is switched on this server,
 * and within a short while on the other servers of the site. Reads are a lookup in a small set.
 */
public final class AppsTurnedOff {

    /** The apps off: their ids, their document types, each app's Java package (ending in a dot) and their labels. */
    public record State(Set<String> apps, Set<String> documents, Map<String, String> packages, Map<String, String> labels) {
        public static final State NONE = new State(Set.of(), Set.of(), Map.of(), Map.of());

        public State {
            apps = Set.copyOf(apps);
            documents = Set.copyOf(documents);
            packages = Map.copyOf(packages);
            labels = Map.copyOf(labels);
        }
    }

    private static volatile State state = State.NONE;

    private AppsTurnedOff() {
    }

    /** Replaces what is off; the server calls this. */
    public static void set(State next) {
        state = next == null ? State.NONE : next;
    }

    public static State current() {
        return state;
    }

    public static boolean any() {
        return !state.apps().isEmpty();
    }

    /** Whether the app (also a document's module) is off. */
    public static boolean app(String appId) {
        return appId != null && state.apps().contains(appId);
    }

    /** Whether the document type belongs to an app that is off. */
    public static boolean document(String documentType) {
        return documentType != null && state.documents().contains(documentType);
    }

    /** The app that is off whose code {@code className} is, such as a hook's or a job's class; empty when none. */
    public static Optional<String> appOfCode(String className) {
        if (className == null) return Optional.empty();
        for (Map.Entry<String, String> app : state.packages().entrySet()) {
            if (className.startsWith(app.getValue())) return Optional.of(app.getKey());
        }
        return Optional.empty();
    }

    public static boolean code(Class<?> type) {
        return type != null && appOfCode(type.getName()).isPresent();
    }

    /** A sentence for a refusal: "The Task app is turned off." */
    public static String refusal(String appId) {
        return "The " + state.labels().getOrDefault(appId, appId) + " app is turned off.";
    }
}
