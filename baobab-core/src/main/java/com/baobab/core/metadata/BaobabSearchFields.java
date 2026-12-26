package com.baobab.core.metadata;

import com.baobab.core.utils.BaobabConstants;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Which fields a "contains" search looks in, in the database: the record name, then the naming field, title-like
 * fields and the list's text columns, physical Data and Text only, at most {@link #MAX}. List search and link pickers
 * search exactly these, and on PostgreSQL each has a trigram index, so a search that finds nothing reads a few index
 * pages. Select fields are matched by their option labels instead, as an exact match.
 */
public final class BaobabSearchFields {
    /** Each index costs every write; a few cover the name, the title and the first list columns. */
    public static final int MAX = 4;
    private static final Set<BFieldType> TEXT = Set.of(BFieldType.DATA, BFieldType.TEXT);
    private static final Set<String> TITLE_LABELS = Set.of("title", "name", "display name", "full name", "subject", "label", "description", "email");

    private BaobabSearchFields() {}

    /** The fieldnames searched, {@code name} first. */
    public static List<String> of(BResourceDefinition definition) {
        LinkedHashSet<String> names = new LinkedHashSet<>(List.of("name"));
        String autoname = definition.autoname() == null ? "" : definition.autoname().trim();
        for (BFieldDefinition field : definition.fields()) {
            if (field.storage() != FieldStorage.PHYSICAL || !TEXT.contains(field.fieldtype())) continue;
            boolean naming = autoname.equals("field:" + field.fieldname());
            boolean title = field.label() != null && TITLE_LABELS.contains(field.label().trim().toLowerCase(Locale.ROOT));
            if (naming || title || field.inListView()) names.add(field.fieldname());
        }
        return names.stream().limit(MAX).toList();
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
