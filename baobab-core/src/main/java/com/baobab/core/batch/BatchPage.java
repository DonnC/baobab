package com.baobab.core.batch;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * One page of a batch, handed to its handler: {@code @Component("statements") ... public BatchOutcome send(BatchPage page)}.
 * For a batch over a document type the items are its records ({@code BaobabDocument}); for a source, what it returned.
 * The handler commits its own writes for the page and should be safe to run again on the same page: a page whose
 * handler fails is run again when the batch is retried.
 *
 * @param number    1 for the first page
 * @param items     this page's items
 * @param arguments the batch's arguments, as given when it started
 * @param batch     the batch's background job, for logs and references
 * @param last      true for the batch's last page, for work that settles once at the end
 * @param attempt   1 the first time this page runs; a page whose handler throws is tried again, up to
 *                  {@value #MAX_ATTEMPTS} times, before the batch fails
 */
public record BatchPage(int number, List<?> items, Map<String, Object> arguments, String batch, boolean last, int attempt) {
    /** How many times a page is tried before its batch fails. */
    public static final int MAX_ATTEMPTS = 5;

    public BatchPage {
        items = items == null ? List.of() : Collections.unmodifiableList(new ArrayList<>(items));
        arguments = arguments == null ? Map.of() : Collections.unmodifiableMap(new LinkedHashMap<>(arguments));
        attempt = Math.max(1, attempt);
    }

    /** A page on its first try. */
    public BatchPage(int number, List<?> items, Map<String, Object> arguments, String batch, boolean last) {
        this(number, items, arguments, batch, last, 1);
    }

    /**
     * True on the page's last try: if the handler throws now, the batch fails. A handler can record what its work did
     * not reach before rethrowing; retrying the batch's background job later carries on from this page.
     */
    public boolean lastAttempt() {
        return attempt >= MAX_ATTEMPTS;
    }

    /** The items as rows, for a batch with {@code select(...)}: each a field-to-value map with {@code id}. */
    @SuppressWarnings("unchecked")
    public List<Map<String, Object>> rows() {
        return items.stream().map(item -> (Map<String, Object>) item).toList();
    }

    /** The items as {@code type}, such as {@code page.items(BaobabDocument.class)}. */
    public <T> List<T> items(Class<T> type) {
        return items.stream().map(type::cast).toList();
    }
}
