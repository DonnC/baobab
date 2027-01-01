package com.baobab.core.mention;

import com.baobab.core.document.BaobabDocument;
import com.baobab.core.utils.BaobabConstants;

import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Set;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * A person or record named in a text. It is stored in the text itself as {@code @[User:<id>|Ana Moyo]}, so the text
 * stays one plain value that can be searched, exported and read without Baobab.
 *
 * @param type  {@code User} for a person, or any document type
 * @param id    the record's id, which stays the same when it is renamed
 * @param label what readers see, as it was when the text was written
 */
public record Mention(String type, String id, String label) {
    private static final int MAX_LABEL = 140;
    private static final Pattern TOKEN = Pattern.compile(
            "@\\[([A-Za-z][A-Za-z0-9_]{0,99}):([0-9a-fA-F]{8}(?:-[0-9a-fA-F]{4}){3}-[0-9a-fA-F]{12})\\|([^\\]|\\r\\n]{1," + MAX_LABEL + "})]");

    /** The label without the characters a mention is written with, and never empty. */
    public Mention {
        id = id.toLowerCase(Locale.ROOT);
        label = label == null ? "" : label.replaceAll("[\\[\\]|\\s]+", " ").trim();
        if (label.length() > MAX_LABEL) label = label.substring(0, MAX_LABEL).trim();
        if (label.isEmpty()) label = type;
    }

    public static Mention user(String id, String label) {
        return new Mention(BaobabConstants.Resources.USER, id, label);
    }

    /** A saved record, by its name. */
    public static Mention of(BaobabDocument record) {
        String type = record.getResourceType() != null ? record.getResourceType() : record.getClass().getSimpleName();
        return new Mention(type, record.getId().toString(), record.getName());
    }

    public boolean person() {
        return BaobabConstants.Resources.USER.equals(type);
    }

    /** Whether both name the same person or record, whatever their labels. */
    public boolean sameAs(Mention other) {
        return type.equals(other.type) && id.equals(other.id);
    }

    /** As it is written in a text. */
    @Override
    public String toString() {
        return "@[" + type + ":" + id + "|" + label + "]";
    }

    /** The mentions in a text, in order. */
    public static Set<Mention> in(String text) {
        Set<Mention> found = new LinkedHashSet<>();
        replace(text, mention -> {
            found.add(mention);
            return "";
        });
        return found;
    }

    /** The text as people read it: {@code @Ana Moyo} instead of the stored form. Use it in emails, exports and reports. */
    public static String plain(String text) {
        return replace(text, mention -> "@" + mention.label());
    }

    public static String replace(String text, Function<Mention, String> with) {
        if (text == null) return null;
        Matcher matcher = TOKEN.matcher(text);
        StringBuilder out = new StringBuilder();
        while (matcher.find()) {
            matcher.appendReplacement(out, Matcher.quoteReplacement(with.apply(new Mention(matcher.group(1), matcher.group(2), matcher.group(3)))));
        }
        return matcher.appendTail(out).toString();
    }
}
