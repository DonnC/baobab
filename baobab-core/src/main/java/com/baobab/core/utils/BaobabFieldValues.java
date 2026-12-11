package com.baobab.core.utils;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/** Reads field values that arrive in more than one shape. Usable by apps as well as the framework. */
public final class BaobabFieldValues {

    private BaobabFieldValues() {
    }

    /**
     * A MultiSelect value as a list of distinct, trimmed strings. Accepts a collection, a JSON list such as
     * {@code ["email","sms"]}, or text separated by commas or new lines, so values saved by older forms still read.
     */
    public static List<String> stringList(Object value) {
        Set<String> values = new LinkedHashSet<>();
        if (value instanceof Collection<?> collection) {
            collection.forEach(entry -> add(values, entry));
        } else if (value != null) {
            String text = value.toString().trim();
            List<?> parsed = text.startsWith("[") ? BaobabJsonUtils.listOrNull(text) : null;
            if (parsed != null) parsed.forEach(entry -> add(values, entry));
            else for (String part : text.split("[,\\r\\n]+")) add(values, part);
        }
        return new ArrayList<>(values);
    }

    /**
     * The stored values of Select or MultiSelect options: one per line, {@code value} or {@code value | Label}.
     * Only the first {@code |} splits, matching vant-flow.
     */
    public static List<String> optionValues(String options) {
        Set<String> values = new LinkedHashSet<>();
        if (options == null) return new ArrayList<>();
        for (String line : options.split("\\R")) {
            int bar = line.indexOf('|');
            add(values, bar < 0 ? line : line.substring(0, bar));
        }
        return new ArrayList<>(values);
    }

    private static void add(Set<String> into, Object entry) {
        if (entry == null) return;
        String text = entry.toString().trim();
        if (!text.isEmpty()) into.add(text);
    }
}
