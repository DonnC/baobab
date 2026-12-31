package com.baobab.server.print;

import com.baobab.core.exception.BaobabPermissionDeniedException;
import com.baobab.core.metadata.BFieldDefinition;
import com.baobab.core.metadata.BFieldType;
import com.baobab.core.metadata.BResourceDefinition;
import com.baobab.core.metadata.BResourceRegistry;
import com.baobab.core.security.BaobabLinkedValues;
import com.baobab.core.security.BaobabReadableRecords;
import com.baobab.core.utils.BaobabUuidUtils;
import com.baobab.server.api.RecordTitle;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The fields of linked records a layout names, read once per printout: {@code ${linked.project.client}} in a template,
 * {@code {{ project.client }}} in a design. Only the paths the layout uses are read, as the person printing may read
 * them, and printed as the record's own fields are: dates, numbers, ticks and Links by their titles.
 */
@Component
class PrintLinked {
    private static final String STEP = "[a-z_][a-z0-9_]*";
    private static final String PATH = STEP + "(?:\\." + STEP + "){1," + BaobabLinkedValues.MAX_LINKS + "}";
    private static final Pattern IN_TEMPLATE = Pattern.compile("linked\\.(" + PATH + ")");
    private static final Pattern IN_DESIGN = Pattern.compile("\\{\\{\\s*(" + PATH + ")\\s*}}");
    /** Groups a design's placeholders already name, so {@code {{ document.title }}} is not a Link. */
    private static final Set<String> OWN = Set.of("document", "printed", "branding", "linked", "page", "approvals");

    private final BaobabLinkedValues linkedValues;
    private final BaobabReadableRecords readable;
    private final BResourceRegistry registry;

    PrintLinked(BaobabLinkedValues linkedValues, BaobabReadableRecords readable, BResourceRegistry registry) {
        this.linkedValues = linkedValues;
        this.readable = readable;
        this.registry = registry;
    }

    /** Nested maps by path ({@code linked.project.client}), for what {@code layoutText} names; empty when it names none. */
    Map<String, Object> read(String documentType, Map<String, Object> record, String layoutText) {
        Set<String> paths = new LinkedHashSet<>();
        Matcher template = IN_TEMPLATE.matcher(layoutText);
        while (template.find()) paths.add(template.group(1));
        Matcher design = IN_DESIGN.matcher(layoutText);
        while (design.find()) {
            String path = design.group(1);
            if (!OWN.contains(path.substring(0, path.indexOf('.')))) paths.add(path);
        }
        if (paths.isEmpty()) return Map.of();
        Map<String, Object> nested = new LinkedHashMap<>();
        List<String> asked = paths.stream().limit(BaobabLinkedValues.MAX_PATHS).toList();
        linkedValues.resolve(documentType, record, asked)
                .forEach((path, found) -> put(nested, path.split("\\."), found == null ? "" : printable(found)));
        return nested;
    }

    private String printable(BaobabLinkedValues.Found found) {
        BFieldDefinition field = registry.find(found.documentType()).flatMap(definition -> definition.fields().stream()
                .filter(candidate -> candidate.fieldname().equals(found.field())).findFirst()).orElse(null);
        if (field == null) return found.value() == null ? "" : String.valueOf(found.value());
        String type = field.fieldtype().name().toLowerCase(Locale.ROOT).replace("_", "");
        Map<String, String> titles = field.fieldtype() == BFieldType.LINK && field.options() != null
                ? title(field.options(), found.value()) : Map.of();
        return PrintModel.format(type, found.value(), titles);
    }

    private Map<String, String> title(String type, Object value) {
        return BaobabUuidUtils.parseUuid(value).flatMap(id -> {
            Optional<BResourceDefinition> definition = registry.find(type);
            try {
                Map<String, Object> record = definition.isEmpty() ? null : readable.of(type).load(List.of(id)).get(id);
                return record == null ? Optional.<Map<String, String>>empty()
                        : Optional.of(Map.of(id.toString(), RecordTitle.of(definition.get(), record)));
            } catch (BaobabPermissionDeniedException unreadable) {
                return Optional.empty();
            }
        }).orElse(Map.of());
    }

    @SuppressWarnings("unchecked")
    private static void put(Map<String, Object> into, String[] parts, Object value) {
        Map<String, Object> at = into;
        for (int i = 0; i < parts.length - 1; i++) {
            Object next = at.get(parts[i]);
            if (!(next instanceof Map)) {
                next = new LinkedHashMap<String, Object>();
                at.put(parts[i], next);
            }
            at = (Map<String, Object>) next;
        }
        at.putIfAbsent(parts[parts.length - 1], value);
    }
}
