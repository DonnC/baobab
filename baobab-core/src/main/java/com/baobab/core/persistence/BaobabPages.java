package com.baobab.core.persistence;

import com.baobab.core.document.BaobabDocument;
import com.baobab.core.exception.BaobabValidationException;
import com.baobab.core.utils.BaobabConstants;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/**
 * Reads every record that matches, a page at a time, so a loop never stops at a page size. Pages follow the records'
 * ids ({@code id > last id}), not offsets: records changed, added or removed while the loop runs are neither skipped
 * nor read twice because of it, and each page costs the same however far in it is. The page size changes how many
 * reads it takes, never the result.
 *
 * <pre>{@code
 * long marked = BaobabPages.each((filters, order, size) -> service.getList("Task", filters, order, size, 0),
 *         List.of(new FilterCriterion("status", SqlFilterOperator.EQ, "Open")), 200, page -> page.forEach(this::remind));
 * }</pre>
 */
public final class BaobabPages {
    /** The page size when none is given. */
    public static final int DEFAULT_SIZE = 200;
    /** The largest page: bigger pages hold more memory and longer transactions for little gain. */
    public static final int MAX_SIZE = 1000;

    private BaobabPages() {
    }

    /** Reads one page: the filters (with the id condition added), id order, and at most {@code size} records. */
    @FunctionalInterface
    public interface Reader<T extends BaobabDocument> {
        List<T> read(List<FilterCriterion> filters, ListOrder order, int size);
    }

    /** Hands every matching record to {@code work}, a page at a time, in id order; returns how many there were. */
    public static <T extends BaobabDocument> long each(Reader<T> reader, List<FilterCriterion> filters, int size, Consumer<List<T>> work) {
        int pageSize = size(size);
        Object after = null;
        long seen = 0;
        while (true) {
            List<T> page = page(reader, filters, after, pageSize);
            if (page.isEmpty()) return seen;
            work.accept(page);
            seen += page.size();
            if (page.size() < pageSize) return seen;
            after = page.get(page.size() - 1).getId();
        }
    }

    /** Every matching record, read a page at a time. For sets known to stay small, such as one person's settings. */
    public static <T extends BaobabDocument> List<T> all(Reader<T> reader, List<FilterCriterion> filters) {
        List<T> found = new ArrayList<>();
        each(reader, filters, DEFAULT_SIZE, found::addAll);
        return found;
    }

    /** One page after {@code after} (an id, or null for the first). */
    public static <T extends BaobabDocument> List<T> page(Reader<T> reader, List<FilterCriterion> filters, Object after, int size) {
        List<FilterCriterion> paged = new ArrayList<>(filters);
        if (after != null) paged.add(new FilterCriterion(BaobabConstants.FIELD_ID, SqlFilterOperator.GT, after));
        return reader.read(paged, ListOrder.ascending(BaobabConstants.FIELD_ID), size(size));
    }

    /** A page size within 1 to {@value #MAX_SIZE}. */
    public static int size(int size) {
        if (size < 1 || size > MAX_SIZE) throw new BaobabValidationException("A page holds 1 to " + MAX_SIZE + " records, not " + size + ".");
        return size;
    }
}
