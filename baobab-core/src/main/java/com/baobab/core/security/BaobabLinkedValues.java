package com.baobab.core.security;

import com.baobab.core.document.BaobabDocument;
import com.baobab.core.exception.BaobabPermissionDeniedException;
import com.baobab.core.exception.BaobabValidationException;
import com.baobab.core.metadata.BFieldDefinition;
import com.baobab.core.metadata.BFieldType;
import com.baobab.core.metadata.BResourceDefinition;
import com.baobab.core.metadata.BResourceRegistry;
import com.baobab.core.metadata.FetchFrom;
import com.baobab.core.utils.BaobabConstants;
import com.baobab.core.utils.BaobabUuidUtils;
import java.util.Objects;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Fields of linked records, as the current user may read them, named as Fill From names them: {@code project.client}
 * is {@code client} of the record the Link {@code project} points to, and {@code project.client.city} follows one more
 * Link. Printouts, reports, REST and apps read other records this way instead of loading whole records.
 *
 * <pre>{@code
 * Map<String, Object> values = Baobab.linked("Task", task, "project.client", "project.owner");
 * }</pre>
 *
 * The same permission, record scopes, shares and field policies apply as in REST. A path that names a missing Link or
 * field, a secret or a table, or a record the user may not read, gives nothing. Up to {@value #MAX_LINKS} Links a
 * path and {@value #MAX_PATHS} paths a call; the records of one type at one depth load together.
 */
@Component
public class BaobabLinkedValues {
    public static final int MAX_PATHS = 50;
    public static final int MAX_LINKS = 3;
    private static final Pattern PATH = Pattern.compile("[a-z_][a-z0-9_]*(\\.[a-z_][a-z0-9_]*){1," + MAX_LINKS + "}");

    private final BaobabReadableRecords readable;
    private final BResourceRegistry registry;

    public BaobabLinkedValues(BaobabReadableRecords readable, BResourceRegistry registry) {
        this.readable = readable;
        this.registry = registry;
    }

    /** Whether {@code text} is shaped like a linked path, such as {@code project.client}. */
    public static boolean isPath(String text) {
        return text != null && PATH.matcher(text).matches();
    }

    /** The value of each path for a record the caller holds, by path; null when out of reach. */
    public Map<String, Object> values(String documentType, BaobabDocument record, Collection<String> paths) {
        Map<String, Object> links = new HashMap<>();
        registry.getRequired(documentType).fields().stream()
                .filter(field -> field.fieldtype() == BFieldType.LINK)
                .forEach(field -> { Object value = record.fieldValue(field.fieldname()); if (value != null) links.put(field.fieldname(), value); });
        return values(documentType, links, paths);
    }

    /** The value of each path for {@code record}, a record of {@code documentType}, by path; null when out of reach. */
    public Map<String, Object> values(String documentType, Map<String, ?> record, Collection<String> paths) {
        Map<String, Object> values = new LinkedHashMap<>();
        resolve(documentType, record, paths).forEach((path, found) -> values.put(path, found == null ? null : found.value()));
        return values;
    }

    /**
     * Where each path ends: the linked record it reached (as the user may read it), its type and the field named, so a
     * caller can format the value as it formats that type. Null for a path that reaches nothing.
     */
    public Map<String, Found> resolve(String documentType, Map<String, ?> record, Collection<String> paths) {
        Set<String> wanted = new LinkedHashSet<>(paths);
        if (wanted.size() > MAX_PATHS) {
            throw new BaobabValidationException("Ask for at most " + MAX_PATHS + " linked fields at a time.");
        }
        BResourceDefinition start = registry.getRequired(documentType);
        // Each path walks one Link per round; the records every path needs from one type load in one call.
        Map<String, Step> steps = new LinkedHashMap<>();
        for (String path : wanted) {
            steps.put(path, isPath(path) ? new Step(List.of(path.split("\\.")), 0, start, record) : null);
        }
        Map<String, Found> found = new LinkedHashMap<>();
        Map<String, Map<UUID, Map<String, Object>>> loaded = new HashMap<>();
        for (int round = 0; round < MAX_LINKS && steps.values().stream().anyMatch(Objects::nonNull); round++) {
            Map<String, Set<UUID>> needed = new HashMap<>();
            Map<String, Hop> hops = new LinkedHashMap<>();
            steps.forEach((path, step) -> {
                Hop hop = step == null ? null : hop(step);
                hops.put(path, hop);
                if (hop != null) needed.computeIfAbsent(hop.type(), type -> new LinkedHashSet<>()).add(hop.id());
            });
            needed.forEach((type, ids) -> {
                Map<UUID, Map<String, Object>> known = loaded.computeIfAbsent(type, ignored -> new HashMap<>());
                List<UUID> missing = ids.stream().filter(id -> !known.containsKey(id)).toList();
                if (!missing.isEmpty()) known.putAll(load(type, missing));
            });
            hops.forEach((path, hop) -> {
                Step step = steps.get(path);
                if (step == null) return; // finished in an earlier round
                if (hop == null) {
                    found.put(path, null);
                    steps.put(path, null);
                    return;
                }
                Map<String, Object> target = loaded.getOrDefault(hop.type(), Map.of()).get(hop.id());
                BResourceDefinition definition = registry.find(hop.type()).orElse(null);
                if (target == null || definition == null) {
                    found.put(path, null);
                    steps.put(path, null);
                } else if (step.at() + 2 == step.parts().size()) {
                    String field = step.parts().get(step.at() + 1);
                    found.put(path, readableField(definition, field) ? new Found(hop.type(), target, field, target.get(field)) : null);
                    steps.put(path, null);
                } else {
                    steps.put(path, new Step(step.parts(), step.at() + 1, definition, target));
                }
            });
        }
        wanted.forEach(path -> found.putIfAbsent(path, null));
        return found;
    }

    /** The Link this step follows next and the record it points to; null when that is not a Link with a value. */
    private Hop hop(Step step) {
        String linkName = step.parts().get(step.at());
        Optional<BFieldDefinition> link = step.definition().fields().stream()
                .filter(field -> field.fieldname().equals(linkName) && field.fieldtype() == BFieldType.LINK && field.options() != null)
                .findFirst();
        if (link.isEmpty()) return null;
        return BaobabUuidUtils.parseUuid(step.record().get(linkName)).map(id -> new Hop(link.get().options(), id)).orElse(null);
    }

    private Map<UUID, Map<String, Object>> load(String type, List<UUID> ids) {
        try {
            return readable.of(type).load(ids);
        } catch (BaobabPermissionDeniedException unreadable) {
            return Map.of();
        }
    }

    private static boolean readableField(BResourceDefinition definition, String field) {
        if (BaobabConstants.FIELD_NAME.equals(field)) return true;
        return definition.fields().stream().anyMatch(candidate -> candidate.fieldname().equals(field) && FetchFrom.copies(candidate));
    }

    /** A path's end: the linked record of {@code documentType} it reached and the value of {@code field} in it. */
    public record Found(String documentType, Map<String, Object> record, String field, Object value) {
    }

    private record Step(List<String> parts, int at, BResourceDefinition definition, Map<String, ?> record) {
        Step {
            parts = new ArrayList<>(parts);
        }
    }

    private record Hop(String type, UUID id) {
    }
}
