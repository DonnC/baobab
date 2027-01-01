package com.baobab.server.home;

import com.baobab.core.Baobab;
import com.baobab.core.counter.BaobabCounters;
import com.baobab.core.document.BaobabDocument;
import com.baobab.core.exception.BaobabPermissionDeniedException;
import com.baobab.core.exception.BaobabValidationException;
import com.baobab.core.metadata.BFieldDefinition;
import com.baobab.core.metadata.BFieldType;
import com.baobab.core.metadata.BResourceDefinition;
import com.baobab.core.metadata.BResourceRegistry;
import com.baobab.core.metadata.FieldStorage;
import com.baobab.core.persistence.BaobabDB;
import com.baobab.core.persistence.BaobabListQueryPlanner;
import com.baobab.core.persistence.FilterCriterion;
import com.baobab.core.persistence.ListQueryPlan;
import com.baobab.core.security.BaobabFieldPolicies;
import com.baobab.core.security.BaobabReadableRecords;
import com.baobab.core.security.TenantContext;
import com.baobab.core.service.DocumentService;
import com.baobab.core.utils.BaobabConstants;
import com.baobab.core.utils.BaobabJsonUtils;
import com.baobab.core.utils.BaobabUuidUtils;
import com.baobab.server.api.AuthorizedDocumentWriter;
import com.baobab.server.api.BaobabDocumentResponseFormatter;
import com.baobab.server.api.BaobabListFilters;
import com.baobab.server.api.RecordTitle;
import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.Arrays;
import java.util.Collection;
import java.util.Locale;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import static com.baobab.server.home.HomePageRules.text;

/**
 * Answers Number, List and Shortcut blocks from what the current user may read: the same permission, record scopes, shares, field
 * policies and filters as a document list.
 */
@Component
@RequiredArgsConstructor
@Slf4j
class HomeData {
    private static final int MAX_BLOCKS = 60;
    private static final int MAX_ROWS = 20;
    private static final int DEFAULT_ROWS = 5;
    private static final Set<BFieldType> NUMBERS = Set.of(BFieldType.INT, BFieldType.FLOAT, BFieldType.CURRENCY);

    private final BResourceRegistry registry;
    private final DocumentService<BaobabDocument> documents;
    private final AuthorizedDocumentWriter access;
    private final BaobabListFilters filters;
    private final BaobabDocumentResponseFormatter formatter;
    private final BaobabFieldPolicies policies;
    private final BaobabReadableRecords readable;
    private final BaobabListQueryPlanner planner;
    private final BaobabDB db;
    private final JdbcTemplate jdbc;
    private final BaobabCounters counters;

    Map<String, Map<String, Object>> answer(List<Map<String, Object>> blocks) {
        if (blocks == null || blocks.size() > MAX_BLOCKS) {
            throw new BaobabValidationException("Ask for at most " + MAX_BLOCKS + " blocks.");
        }
        Map<String, Map<String, Object>> answers = new LinkedHashMap<>();
        for (Map<String, Object> block : blocks) {
            if (block.get("settings") instanceof Map<?, ?> settings && !text(settings.get("document")).isBlank()) {
                answers.put(text(block.get("fieldname")), one(text(block.get("type")), settings));
            }
        }
        return answers;
    }

    /** One block that cannot be answered does not keep the others from showing. */
    private Map<String, Object> one(String kind, Map<?, ?> settings) {
        try {
            String type = text(settings.get("document"));
            BResourceDefinition definition = registry.find(type).orElseThrow(() ->
                    new BaobabValidationException("There is no document type " + type + "."));
            if (!access.canRead(type)) {
                throw new BaobabPermissionDeniedException("You do not have access to " + definition.resourceLabel() + ".");
            }
            List<FilterCriterion> criteria = new ArrayList<>(filters.parse(type, filterText(settings.get("filters"))));
            criteria.addAll(access.conditions(type, criteria));
            Object value = "List".equals(kind) ? rows(definition, criteria, settings) : number(definition, criteria, settings);
            return Map.of("value", value);
        } catch (BaobabPermissionDeniedException denied) {
            // Desk leaves such a block out; the message stays for other callers.
            return Map.of("error", denied.getMessage(), "denied", true);
        } catch (BaobabValidationException refused) {
            return Map.of("error", refused.getMessage());
        } catch (RuntimeException failure) {
            log.warn("A home block could not load; failureType={}", failure.getClass().getSimpleName());
            return Map.of("error", "Could not load this.");
        }
    }

    /** Filters as a list request takes them, or as rows of {@code field}, {@code op} and {@code value}, as people fill in a table. */
    private static String filterText(Object value) {
        if (!(value instanceof List<?> filters)) {
            return value == null ? null : value.toString();
        }
        return BaobabJsonUtils.toJson(filters.stream().map(HomeData::triple).toList());
    }

    private static Object triple(Object filter) {
        if (!(filter instanceof Map<?, ?> row)) {
            return filter;
        }
        String op = text(row.get("op")).isBlank() ? "=" : text(row.get("op"));
        Object value = row.get("value") instanceof List<?> list ? list : text(row.get("value")).trim();
        if (value instanceof String words && "in".equals(op)) {
            value = Arrays.stream(words.split(",")).map(String::trim).filter(word -> !word.isEmpty()).toList();
        } else if (value instanceof String words && "like".equals(op)) {
            value = "%" + words + "%";
        }
        return List.of(text(row.get("field")), op, value);
    }

    /** Home numbers counted no further than this; beyond it a block reads "10,000+". */
    static final int NUMBER_CAP = 10_000;
    /**
     * Each person's numbers, keyed by who asks, exactly what is counted and the type's change count, so a home opened
     * again and again does not count again, yet shows a save at once on every server. Record scopes are in the
     * criteria, so nobody sees another person's number. The minute's expiry catches changes made without Baobab.
     */
    private final Cache<String, Object> numbers = Caffeine
            .newBuilder().expireAfterWrite(Duration.ofMinutes(1)).maximumSize(10_000).build();

    private Object number(BResourceDefinition definition, List<FilterCriterion> criteria, Map<?, ?> settings) {
        var signedIn = SecurityContextHolder.getContext().getAuthentication();
        String key = String.join("|", definition.tenantScoped() ? TenantContext.requireTenantId() : "",
                signedIn == null ? "" : signedIn.getName(), definition.resourceName(), text(settings.get("sum")), criteria.toString(),
                Long.toString(changes(definition.resourceName())));
        return numbers.get(key, ignored -> counted(definition, criteria, settings));
    }

    private long changes(String type) {
        try {
            return counters.recordChanges(type);
        } catch (RuntimeException unavailable) {
            return -1; // Counted again after the minute, as before.
        }
    }

    private Object counted(BResourceDefinition definition, List<FilterCriterion> criteria, Map<?, ?> settings) {
        String sum = text(settings.get("sum"));
        if (sum.isBlank()) {
            long count = documents.countUpTo(definition.resourceName(), criteria, NUMBER_CAP + 1)
                    .orElseThrow(() -> new BaobabValidationException(definition.resourceLabel() + " cannot be counted."));
            return count > NUMBER_CAP ? String.format(Locale.ROOT, "%,d+", NUMBER_CAP) : count;
        }
        BFieldDefinition field = field(definition, sum);
        if (!NUMBERS.contains(field.fieldtype()) || field.storage() != FieldStorage.PHYSICAL) {
            throw new BaobabValidationException(field.label() + " cannot be added up.");
        }
        ListQueryPlan ids = planner.planIdQuery(definition, criteria, definition.tenantScoped() ? TenantContext.requireTenantId() : null);
        BigDecimal total = jdbc.queryForObject("SELECT SUM(" + field.fieldname() + ") FROM " + db.table(definition.resourceName())
                + " WHERE id IN (" + ids.sql() + ")", BigDecimal.class, ids.parameters().toArray());
        return total == null ? BigDecimal.ZERO : total;
    }

    private List<Map<String, Object>> rows(BResourceDefinition definition, List<FilterCriterion> criteria, Map<?, ?> settings) {
        String type = definition.resourceName();
        int limit = settings.get("limit") == null || text(settings.get("limit")).isBlank() ? DEFAULT_ROWS : limit(text(settings.get("limit")));
        List<Map<String, Object>> records = documents.getList(type, criteria,
                        filters.order(type, text(settings.get("order_by")), text(settings.get("order"))), limit, 0).stream()
                .map(record -> formatter.format(type, documents.toDocumentMap(type, record))).toList();
        Map<String, String> descriptions = shown(definition, text(settings.get("show")), records);
        Map<String, String> badges = shown(definition, text(settings.get("badge")), records);
        Map<String, String> changed = changedRecords(type, records);
        // Rows that would read the same (copies of one workflow, say) also say when each was last changed.
        Map<String, Long> sameTitle = records.stream().collect(Collectors.groupingBy(
                record -> RecordTitle.of(definition, record), Collectors.counting()));
        List<Map<String, Object>> rows = records.stream().map(record -> {
            String name = text(record.get("name"));
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("name", name);
            if (changed.containsKey(name)) {
                // A record change has no title of its own: it reads as the record it changed, then what, who and when.
                row.put("label", changed.get(name));
                row.put("description", String.join(" · ", Stream.of(words(text(record.get("ref_type"))),
                        text(record.get("changed_by")), readableTime(text(record.get("created_at")))).filter(part -> !part.isBlank()).toList()));
                return row;
            }
            row.put("label", RecordTitle.of(definition, record));
            String description = descriptions.getOrDefault(name, "");
            if (sameTitle.getOrDefault(text(row.get("label")), 0L) > 1) {
                String when = readableTime(text(record.get("modified_at")));
                if (!when.isBlank()) description = description.isBlank() ? "changed " + when : description + " · changed " + when;
            }
            if (!description.isBlank()) row.put("description", description);
            if (badges.containsKey(name)) row.put("badge", badges.get(name));
            return row;
        }).toList();
        return rows;
    }

    /** A field's value for each record, by record name; a linked record shows its title when the user may read it. */
    private Map<String, String> shown(BResourceDefinition definition, String fieldname, List<Map<String, Object>> records) {
        if (fieldname.isBlank()) {
            return Map.of();
        }
        BFieldDefinition field = field(definition, fieldname);
        Map<String, String> values = new LinkedHashMap<>();
        for (Map<String, Object> record : records) {
            String value = readable(field, text(record.get(fieldname)));
            if (!value.isBlank()) values.put(text(record.get("name")), value);
        }
        if (field.fieldtype() != BFieldType.LINK || field.options() == null || registry.find(field.options()).isEmpty()) {
            return values;
        }
        Map<String, String> titles = titles(field.options(), values.values());
        values.replaceAll((name, id) -> titles.get(id));
        values.values().removeIf(Objects::isNull);
        return values;
    }

    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH);

    /** A date reads as "30 Dec 2026" on a second line or badge, not as stored ("2026-12-30T00:00:00"). */
    private static String readable(BFieldDefinition field, String value) {
        if (value.length() < 10 || (field.fieldtype() != BFieldType.DATE && field.fieldtype() != BFieldType.DATETIME)) return value;
        try {
            String text = field.fieldtype() == BFieldType.DATE ? LocalDate.parse(value.substring(0, 10)).format(DAY)
                    : LocalDateTime.parse(value.length() > 19 ? value.substring(0, 19) : value).format(DAY)
                      + " " + value.substring(11, Math.min(16, value.length()));
            return text;
        } catch (DateTimeParseException notADate) {
            return value;
        }
    }

    /**
     * For a list of record changes (Version), the title of each changed record, read in one batch per document type and
     * only where the person may read that record; otherwise the document type, never an id.
     */
    private Map<String, String> changedRecords(String type, List<Map<String, Object>> records) {
        if (!BaobabConstants.Resources.VERSION.equals(type)) return Map.of();
        Map<String, List<Map<String, Object>>> byType = records.stream()
                .collect(Collectors.groupingBy(record -> text(record.get("ref_type")), LinkedHashMap::new, Collectors.toList()));
        Map<String, String> labels = new LinkedHashMap<>();
        byType.forEach((refType, group) -> {
            Map<String, String> titles = refType.isBlank() || registry.find(refType).isEmpty() ? Map.of()
                    : titles(refType, group.stream().map(record -> text(record.get("ref_id"))).filter(id -> BaobabUuidUtils.parseUuid(id).isPresent()).toList());
            for (Map<String, Object> record : group) {
                String title = titles.get(text(record.get("ref_id")));
                labels.put(text(record.get("name")), title == null || title.isBlank() ? words(refType) + " record" : title);
            }
        });
        return labels;
    }

    /** {@code SupplierPayment} reads as {@code Supplier Payment}. */
    private static String words(String type) {
        return type.replaceAll("(?<=[a-z0-9])(?=[A-Z])", " ");
    }

    private static String readableTime(String value) {
        if (value.length() < 16) return value;
        try {
            return Baobab.settings().regional().dateTime(OffsetDateTime.parse(value).toInstant());
        } catch (DateTimeParseException notATime) {
            return value;
        }
    }

    private Map<String, String> titles(String type, Collection<String> ids) {
        if (!access.canRead(type)) {
            return Map.of();
        }
        List<UUID> found = ids.stream().distinct().map(BaobabUuidUtils::toUuid).toList();
        BResourceDefinition linked = registry.getRequired(type);
        return readable.of(type).load(found).entrySet().stream()
                .collect(Collectors.toMap(entry -> entry.getKey().toString(), entry -> text(RecordTitle.of(linked, entry.getValue()))));
    }

    private BFieldDefinition field(BResourceDefinition definition, String fieldname) {
        return definition.fields().stream()
                .filter(field -> field.fieldname().equals(fieldname) && !policies.unreadableFields(definition).contains(fieldname))
                .findFirst()
                .orElseThrow(() -> new BaobabValidationException(definition.resourceLabel() + " has no field " + fieldname + " to show."));
    }

    private static int limit(String value) {
        try {
            return Math.clamp(Integer.parseInt(value.trim()), 1, MAX_ROWS);
        } catch (NumberFormatException exception) {
            throw new BaobabValidationException("The number of rows must be a whole number.");
        }
    }
}
