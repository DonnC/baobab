package com.baobab.core.metadata;

import com.baobab.core.exception.BaobabConfigurationException;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * An index over several fields of one document type, in the order given, such as {@code unit, to_date, from_date}.
 * Use it when lists filter on one field and narrow by others, so the database reads only the matching rows instead of
 * every record of the first field: for example the current rows of a unit among years of past ones. One field is
 * indexed with the field's own {@code indexed} flag instead. On a tenant-scoped type the workspace comes first.
 *
 * @param fields 2 to {@value #MAX_FIELDS} fields stored in their own columns, most selective equality filter first
 */
public record BIndexDefinition(@JsonProperty("fields") List<String> fields) {

    public static final int MAX_FIELDS = 4;
    /** The most such indexes one document type may declare: each one costs every save of that type. */
    public static final int MAX_INDEXES = 5;

    public BIndexDefinition {
        fields = fields == null ? List.of() : List.copyOf(fields);
    }

    /** Checks every index of {@code definition}: known, distinct fields, 2 to 4 each, and no two alike. */
    static List<BIndexDefinition> check(String resourceName, List<BIndexDefinition> indexes, List<BFieldDefinition> fields) {
        if (indexes == null || indexes.isEmpty()) return List.of();
        if (indexes.size() > MAX_INDEXES) {
            throw new BaobabConfigurationException(resourceName + " declares " + indexes.size()
                    + " indexes; at most " + MAX_INDEXES + " are allowed, because each one slows every save");
        }
        Set<String> known = new HashSet<>();
        fields.forEach(field -> known.add(field.fieldname()));
        Set<List<String>> seen = new HashSet<>();
        for (BIndexDefinition index : indexes) {
            List<String> names = index == null ? List.of() : index.fields();
            if (names.size() < 2 || names.size() > MAX_FIELDS) {
                throw new BaobabConfigurationException(resourceName + ": an index needs 2 to " + MAX_FIELDS
                        + " fields; index one field with its own \"indexed\" setting");
            }
            if (new HashSet<>(names).size() != names.size()) {
                throw new BaobabConfigurationException(resourceName + ": an index names the same field twice: " + names);
            }
            for (String name : names) {
                if (!known.contains(name)) {
                    throw new BaobabConfigurationException(resourceName + ": an index names " + name + ", which is not a field");
                }
            }
            if (!seen.add(names)) {
                throw new BaobabConfigurationException(resourceName + ": the index on " + names + " is declared twice");
            }
        }
        return List.copyOf(indexes);
    }
}
