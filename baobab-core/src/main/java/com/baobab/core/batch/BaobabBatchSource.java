package com.baobab.core.batch;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;

/**
 * Where a batch gets its items when they are not simply the records of one document type, such as the people of
 * several roles. A Spring bean, named when the batch starts, so a batch that resumes after a restart finds it again.
 *
 * <p>Each call returns the next items after {@code after} (null for the first), at most {@code size}, and where the
 * next call starts. Order by something unique and stable (an id, an email), so items are never skipped or repeated.
 */
public interface BaobabBatchSource {

    /** The next items after {@code after}, at most {@code size}. */
    Slice next(Map<String, Object> arguments, String after, int size);

    /** How many items there are, for progress; -1 when it is not known in advance. */
    default long count(Map<String, Object> arguments) {
        return -1;
    }

    /** Items, and where the next call starts: null when these are the last. */
    record Slice(List<?> items, String nextAfter) {
        public Slice {
            items = items == null ? List.of() : Collections.unmodifiableList(new ArrayList<>(items));
        }

        public static Slice last(List<?> items) {
            return new Slice(items, null);
        }
    }
}
