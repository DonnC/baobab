package com.baobab.core.security;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.Collection;
import java.util.Locale;
import java.util.Set;
import java.util.TreeSet;

/**
 * What a user may do with one document: the standard operations, plus the document's own actions
 * (approve, reject, dispatch...) that an app declares with {@code @BaobabMethod(permission = "...")}.
 * Code asks for an action; roles only group grants, so administrators decide who holds them.
 */
public record BaobabDocumentPermission(
        @JsonProperty("access") boolean access,
        @JsonProperty("read") boolean read,
        @JsonProperty("create") boolean create,
        @JsonProperty("write") boolean write,
        @JsonProperty("delete") boolean delete,
        @JsonProperty("design") boolean design,
        @JsonProperty("actions") Set<String> actions) {

    /** Grants every action, for roles that hold everything. */
    public static final String ALL_ACTIONS = "*";

    public BaobabDocumentPermission {
        actions = actions == null ? Set.of() : Set.copyOf(actions);
    }

    public BaobabDocumentPermission(boolean access, boolean read, boolean create, boolean write, boolean delete, boolean design) {
        this(access, read, create, write, delete, design, Set.of());
    }

    public boolean allows(String action) {
        if (action == null || action.isBlank()) {
            return false;
        }
        return switch (action.trim().toUpperCase(Locale.ROOT)) {
            case "ACCESS" -> access;
            case "READ" -> read;
            case "CREATE" -> create;
            case "WRITE" -> write;
            case "DELETE" -> delete;
            case "DESIGN" -> design;
            default -> actions.contains(ALL_ACTIONS) || actions.contains(normalizeAction(action));
        };
    }

    public static BaobabDocumentPermission none() {
        return new BaobabDocumentPermission(false, false, false, false, false, false);
    }

    public static BaobabDocumentPermission full() {
        return new BaobabDocumentPermission(true, true, true, true, true, true, Set.of(ALL_ACTIONS));
    }

    public BaobabDocumentPermission merge(BaobabDocumentPermission other) {
        if (other == null) {
            return this;
        }
        Set<String> merged = new TreeSet<>(actions);
        merged.addAll(other.actions);
        return new BaobabDocumentPermission(
                access || other.access,
                read || other.read,
                create || other.create,
                write || other.write,
                delete || other.delete,
                design || other.design,
                merged);
    }

    /** Actions are compared in lower case, without surrounding spaces. */
    public static String normalizeAction(String action) {
        return action == null ? "" : action.trim().toLowerCase(Locale.ROOT);
    }

    /** Reads a stored list: one action per line or separated by commas. */
    public static Set<String> parseActions(Object stored) {
        Set<String> parsed = new TreeSet<>();
        if (stored instanceof Collection<?> values) {
            values.forEach(value -> addAction(parsed, value));
        } else if (stored != null) {
            for (String part : stored.toString().split("[,\\n]")) {
                addAction(parsed, part);
            }
        }
        return parsed;
    }

    private static void addAction(Set<String> into, Object value) {
        String action = normalizeAction(value == null ? null : value.toString());
        if (!action.isEmpty()) {
            into.add(action);
        }
    }
}
