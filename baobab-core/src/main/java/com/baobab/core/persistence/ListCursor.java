package com.baobab.core.persistence;

import com.baobab.core.document.BaobabDocument;
import com.baobab.core.exception.BaobabValidationException;
import com.baobab.core.utils.BaobabJsonUtils;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * Where the next page of a list starts: the last row's sort value, its {@code modified_at}, {@code created_at} and id,
 * as an opaque text. The next page is read with conditions that start right after that row, so the database seeks to
 * it through the list's index instead of reading and skipping every earlier row as an offset does. Page 50,000 costs
 * what page 2 does, and rows added or changed meanwhile never shift a page.
 *
 * <pre>{@code
 * Page<Invoice> page = invoices.getPage("Invoice", filters, ListOrder.descending("posting_date"), null, 50);
 * while (page.next() != null) {
 *     page = invoices.getPage("Invoice", filters, ListOrder.descending("posting_date"), page.next(), 50);
 * }
 * }</pre>
 *
 * A cursor belongs to the order it was made for; using it with another order is refused. It holds sort values, not
 * access: the next page applies the same filters and record limits as the first.
 */
public final class ListCursor {
    private ListCursor() {
    }

    /** A page of records and the cursor of the page after it, or null on the last page. */
    public record Page<T>(List<T> records, String next) {
    }

    /** The cursor after this record, in this order (null for newest first). */
    public static String after(ListOrder order, BaobabDocument last) {
        Objects.requireNonNull(last, "last");
        Object value = order == null ? null : last.fieldValue(order.field());
        return of(order, value, last.getModifiedAt(), last.getCreatedAt(), last.getId());
    }

    /** The cursor after this row of a projected list; the row must hold id, modified_at, created_at and the sort field. */
    public static String after(ListOrder order, Map<String, ?> last) {
        Object value = order == null ? null : last.get(order.field());
        return of(order, value, instant(last.get("modified_at")), instant(last.get("created_at")), uuid(last.get("id")));
    }

    static String of(ListOrder order, Object value, Instant modifiedAt, Instant createdAt, UUID id) {
        if (modifiedAt == null || createdAt == null || id == null)
            throw new IllegalArgumentException("A list cursor needs the row's id, modified_at and created_at.");
        Map<String, Object> at = new LinkedHashMap<>();
        at.put("o", order == null ? "" : order.field());
        at.put("d", order == null || order.descending());
        at.put("v", plain(value));
        at.put("m", modifiedAt.toString());
        at.put("c", createdAt.toString());
        at.put("i", id.toString());
        return Base64.getUrlEncoder().withoutPadding().encodeToString(BaobabJsonUtils.toJson(at).getBytes(StandardCharsets.UTF_8));
    }

    /** The fields a projected list must also read so its last row can make a cursor. */
    public static List<String> fieldsNeeded(ListOrder order) {
        List<String> fields = new ArrayList<>(List.of("id", "modified_at", "created_at"));
        if (order != null && !fields.contains(order.field())) fields.add(order.field());
        return fields;
    }

    /**
     * The conditions that start a page right after the cursor's row, to add to the list's own filters. Refused when the
     * cursor is not one Baobab made, or was made for another order.
     */
    public static List<FilterCriterion> conditions(ListOrder order, String cursor) {
        Map<String, Object> at;
        try {
            String text = new String(Base64.getUrlDecoder().decode(cursor), StandardCharsets.UTF_8);
            if (!text.startsWith("{")) throw new IllegalArgumentException("not a cursor");
            at = BaobabJsonUtils.toMap(text);
        } catch (RuntimeException notOurs) {
            throw new BaobabValidationException("after: not a list cursor. Use the X-Next-Cursor of the page before.");
        }
        String field = order == null ? "" : order.field();
        boolean descending = order == null || order.descending();
        if (!field.equals(String.valueOf(at.get("o"))) || descending != Boolean.TRUE.equals(at.get("d")))
            throw new BaobabValidationException("after: this cursor was made for another order. Keep order_by and order the same across pages.");
        Instant modified;
        Instant created;
        UUID id;
        try {
            modified = Instant.parse(String.valueOf(at.get("m")));
            created = Instant.parse(String.valueOf(at.get("c")));
            id = UUID.fromString(String.valueOf(at.get("i")));
        } catch (RuntimeException broken) {
            throw new BaobabValidationException("after: not a list cursor. Use the X-Next-Cursor of the page before.");
        }
        java.sql.Timestamp m = java.sql.Timestamp.from(modified);
        java.sql.Timestamp c = java.sql.Timestamp.from(created);
        // Newest first, then the id: (modified_at, created_at, id) < the cursor's.
        FilterCriterion tie = FilterCriterion.anyOf(
                List.of(new FilterCriterion("modified_at", SqlFilterOperator.LT, m)),
                List.of(new FilterCriterion("modified_at", SqlFilterOperator.EQ, m), new FilterCriterion("created_at", SqlFilterOperator.LT, c)),
                List.of(new FilterCriterion("modified_at", SqlFilterOperator.EQ, m), new FilterCriterion("created_at", SqlFilterOperator.EQ, c),
                        new FilterCriterion("id", SqlFilterOperator.LT, id)));
        if (order == null) {
            // The leading bound lets the newest-first index start at the cursor instead of at the newest row.
            return List.of(new FilterCriterion("modified_at", SqlFilterOperator.LTE, m), tie);
        }
        Object value = at.get("v");
        if (value == null) {
            // Empty values sort last: after an empty one come only empty ones further on.
            return List.of(new FilterCriterion(field, SqlFilterOperator.EQ, null), tie);
        }
        return List.of(FilterCriterion.anyOf(
                List.of(new FilterCriterion(field, descending ? SqlFilterOperator.LT : SqlFilterOperator.GT, value)),
                List.of(new FilterCriterion(field, SqlFilterOperator.EQ, value), tie),
                List.of(new FilterCriterion(field, SqlFilterOperator.EQ, null))));
    }

    private static Object plain(Object value) {
        if (value == null || value instanceof String || value instanceof Number || value instanceof Boolean) return value;
        if (value instanceof java.util.Date date) return date.toInstant().toString();
        return value.toString();
    }

    private static Instant instant(Object value) {
        if (value == null) return null;
        if (value instanceof Instant instant) return instant;
        if (value instanceof java.sql.Timestamp stamp) return stamp.toInstant();
        if (value instanceof java.time.OffsetDateTime offset) return offset.toInstant();
        if (value instanceof java.time.LocalDateTime local) return local.toInstant(java.time.ZoneOffset.UTC);
        return Instant.parse(value.toString());
    }

    private static UUID uuid(Object value) {
        if (value == null) return null;
        return value instanceof UUID id ? id : UUID.fromString(value.toString());
    }
}
