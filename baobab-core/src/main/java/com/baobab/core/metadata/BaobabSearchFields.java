package com.baobab.core.metadata;

import com.baobab.core.utils.BaobabConstants;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Which fields a "contains" search looks in, in the database: the record name, the field a type is named after (its
 * value can be edited later while the name stays), name fields kept in extra data, then title-like fields and the list's text columns, physical Data and Text,
 * at most {@link #MAX}. List search and link pickers
 * search exactly these, and on PostgreSQL each has a trigram index, so a search that finds nothing reads a few index
 * pages. Select fields are matched by their option labels instead, as an exact match.
 */
public final class BaobabSearchFields {
    /** Each index costs every write; a few cover the name, the title and the first list columns. */
    public static final int MAX = 4;
    private static final Set<BFieldType> TEXT = Set.of(BFieldType.DATA, BFieldType.TEXT);
    private static final Set<String> TITLE_LABELS = Set.of("title", "name", "display name", "full name", "subject", "label", "description", "email");
    /** Name fields kept in extra data are searched too (people are found by the name they go by), with an index on the value. */
    private static final Set<String> JSON_NAME_LABELS = Set.of("title", "name", "display name", "full name");

    private BaobabSearchFields() {}

    /** The fieldnames searched, {@code name} first. */
    public static List<String> of(BResourceDefinition definition) {
        LinkedHashSet<String> names = new LinkedHashSet<>(List.of("name"));
        String autoname = definition.autoname() == null ? "" : definition.autoname().trim();
        for (BFieldDefinition field : definition.fields()) {
            if (nameInExtraData(field)) {
                names.add(field.fieldname());
                continue;
            }
            if (field.storage() != FieldStorage.PHYSICAL || !TEXT.contains(field.fieldtype())) continue;
            // A user's email is their name and cannot drift from it; any other naming field can be edited later, so it
            // is searched wherever it is shown.
            boolean naming = autoname.equals("field:" + field.fieldname());
            if (naming && BaobabConstants.Resources.USER.equals(definition.resourceName())) continue;
            boolean title = field.label() != null && TITLE_LABELS.contains(field.label().trim().toLowerCase(Locale.ROOT));
            if (naming) {
                // Right after the name, so the limit never leaves it out.
                LinkedHashSet<String> ordered = new LinkedHashSet<>(List.of("name", field.fieldname()));
                ordered.addAll(names);
                names = ordered;
            } else if (title || field.inListView()) {
                names.add(field.fieldname());
            }
        }
        return names.stream().limit(MAX).toList();
    }

    /** A Data field kept in extra data whose label says it is the record's name, such as a person's display name. */
    public static boolean nameInExtraData(BFieldDefinition field) {
        return field.storage() != FieldStorage.PHYSICAL && field.fieldtype() == BFieldType.DATA && field.label() != null
                && JSON_NAME_LABELS.contains(field.label().trim().toLowerCase(Locale.ROOT));
    }

    /** Select fields a search matches by option label: those in the list view, stored in a real column. */
    public static List<BFieldDefinition> selects(BResourceDefinition definition) {
        return definition.fields().stream()
                .filter(field -> field.fieldtype() == BFieldType.SELECT && field.storage() == FieldStorage.PHYSICAL && field.inListView())
                .toList();
    }

    /**
     * Whether a type's records are searched by people, so it gets search indexes: not table rows (read through their
     * record) and not server-written logs and evidence, whose screens filter rather than search.
     */
    public static boolean searched(BResourceDefinition definition, boolean tableRows) {
        return !tableRows && !BaobabConstants.Resources.SERVER_MANAGED.contains(definition.resourceName());
    }
}
