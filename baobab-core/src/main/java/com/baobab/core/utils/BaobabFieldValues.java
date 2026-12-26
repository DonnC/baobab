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
    /** A Check value as true or false: true, 1, "1", "true" and "yes" are ticked; anything else is not. */
    public static boolean isTruthy(Object value) {
        if (value instanceof Boolean bool) return bool;
        if (value instanceof Number number) return number.doubleValue() != 0;
        if (value == null) return false;
        String text = value.toString().trim().toLowerCase(java.util.Locale.ROOT);
        return text.equals("1") || text.equals("true") || text.equals("yes");
    }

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

    /**
     * The stored values of the options whose value or label contains {@code text}, case ignored: how a search on a
     * Select field becomes an exact match on its values.
     */
    public static List<String> optionValuesMatching(String options, String text) {
        List<String> matching = new ArrayList<>();
        if (options == null || text == null || text.isBlank()) return matching;
        String wanted = text.trim().toLowerCase(java.util.Locale.ROOT);
        for (String line : options.split("\\R")) {
            if (!line.toLowerCase(java.util.Locale.ROOT).contains(wanted)) continue;
            int bar = line.indexOf('|');
            String value = (bar < 0 ? line : line.substring(0, bar)).trim();
            if (!value.isEmpty() && !matching.contains(value)) matching.add(value);
        }
        return matching;
    }

    private static void add(Set<String> into, Object entry) {
        if (entry == null) return;
        String text = entry.toString().trim();
        if (!text.isEmpty()) into.add(text);
    }
}
