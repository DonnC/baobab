package com.baobab.core.generator;

import com.baobab.core.generator.BaobabGeneratorService.FieldModel;
import com.baobab.core.generator.BaobabGeneratorService.ForeignKeyModel;
import com.baobab.core.generator.BaobabGeneratorService.IndexModel;
import com.baobab.core.generator.SchemaDifference.Kind;
import com.baobab.core.metadata.BResourceDefinition;
import com.baobab.core.metadata.BResourceRegistry;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.jspecify.annotations.Nullable;

/**
 * Compares the database with the document definitions, by the same rules as the sync at startup. It only reads.
 * It does not check the current user's permissions: an app that shows the result decides who may see it.
 */
public class BaobabSchema {

    private static final List<String> BASE_COLUMNS = List.of("id", "name", "tenant_id", "owner", "created_at", "modified_at",
            "created_by", "modified_by", "docstatus", "version", "additional_data");
    /** Tables the framework keeps for itself that are named like a document's. */
    private static final Set<String> FRAMEWORK_TABLES = Set.of("tabnamingsequence");
    private static final String KEPT_PREFIX = "__del_";

    private final BResourceRegistry registry;
    private final BaobabGeneratorService generator;
    private final BaobabMigrationService database;

    public BaobabSchema(BResourceRegistry registry, BaobabGeneratorService generator, BaobabMigrationService database) {
        this.registry = registry;
        this.generator = generator;
        this.database = database;
    }

    /** Every difference in the database, document by document, then tables no document uses. */
    public List<SchemaDifference> differences() {
        List<SchemaDifference> found = new ArrayList<>();
        Set<String> used = new HashSet<>(FRAMEWORK_TABLES);
        registry.listAll().stream().sorted(Comparator.comparing(BResourceDefinition::resourceName)).forEach(definition -> {
            used.add(definition.tableName().toLowerCase(Locale.ROOT));
            found.addAll(compare(definition));
        });
        database.getDocumentTables().stream().filter(table -> !used.contains(lower(table))).sorted()
                .forEach(table -> found.add(new SchemaDifference(null, table, null, Kind.UNUSED_TABLE, "No document uses this table")));
        return found;
    }

    /** The differences of one document type. */
    public List<SchemaDifference> differences(String documentType) {
        return compare(registry.getRequired(documentType));
    }

    private List<SchemaDifference> compare(BResourceDefinition definition) {
        if (definition.virtualDocument()) {
            return List.of();
        }
        List<String> columns = database.getExistingColumns(definition.tableName());
        List<SchemaDifference> found = new ArrayList<>();
        if (columns.isEmpty()) {
            return List.of(new SchemaDifference(definition.resourceName(), definition.tableName(), null, Kind.MISSING_TABLE,
                    "The table is missing"));
        }
        Report report = new Report(definition, found);
        Map<String, Object> planned = generator.plannedChanges(definition);
        // A missing or retyped column gets its index and foreign key with it, so those are not reported again.
        Set<String> reported = new HashSet<>();

        BASE_COLUMNS.stream().filter(column -> !columns.contains(column))
                .forEach(column -> report.add(column, Kind.MISSING_COLUMN, "The column is missing"));
        for (FieldModel field : BaobabSchema.<FieldModel>list(planned, "newFields")) {
            reported.add(lower(field.getDbColumnName()));
            report.add(field.getDbColumnName(), Kind.MISSING_COLUMN, "The column is missing");
        }
        List<FieldModel> retyped = list(planned, "retypedFields");
        if (!retyped.isEmpty()) {
            Map<String, String> types = database.getExistingColumnTypes(definition.tableName());
            for (FieldModel field : retyped) {
                reported.add(lower(field.getDbColumnName()));
                report.add(field.getDbColumnName(), Kind.WRONG_TYPE, "The column holds " + types.get(lower(field.getDbColumnName()))
                        + ", the field needs " + BaobabMigrationService.typeFamily(field.getSqlType()));
            }
        }
        for (String column : BaobabSchema.<String>list(planned, "retiredFields")) {
            report.add(column, Kind.UNKNOWN_COLUMN, "The document has no such field");
        }
        for (ForeignKeyModel key : BaobabSchema.<ForeignKeyModel>list(planned, "linkForeignKeys")) {
            if (!reported.contains(lower(key.getBaseColumnName()))) {
                report.add(key.getBaseColumnName(), Kind.MISSING_LINK, "The foreign key to " + key.getReferencedTableName() + " is missing");
            }
        }
        if (Boolean.TRUE.equals(planned.get("childForeignKeyMissing")) && !reported.contains("parent_id")) {
            report.add("parent_id", Kind.MISSING_LINK, "The foreign key to the parent document is missing");
        }
        Set<String> wanted = new HashSet<>();
        for (IndexModel index : BaobabSchema.<IndexModel>list(planned, "createIndexes")) {
            wanted.add(index.getIndexName());
            if (!reported.contains(index.getColumn())) {
                report.add(index.getColumn(), Kind.MISSING_INDEX, (index.isUnique() ? "The unique index " : "The index ") + index.getIndexName() + " is missing");
            }
        }
        for (String index : BaobabSchema.<String>list(planned, "dropIndexes")) {
            if (!wanted.contains(index)) {
                report.add(null, Kind.UNKNOWN_INDEX, "No field needs the index " + index);
            }
        }
        for (String column : BaobabSchema.<String>list(planned, "waitingIndexes")) {
            report.add(column, Kind.UNIQUE_WAITING, "Existing records share a value, so the unique index waits. New duplicates are refused");
        }
        columns.stream().filter(column -> column.startsWith(KEPT_PREFIX)).sorted()
                .forEach(column -> report.add(column, Kind.KEPT_COLUMN, "Old data, kept when the field was removed or changed type"));
        return found;
    }

    private static String lower(String name) {
        return name.toLowerCase(Locale.ROOT);
    }

    private record Report(BResourceDefinition definition, List<SchemaDifference> found) {
        void add(@Nullable String field, Kind kind, String detail) {
            found.add(new SchemaDifference(definition.resourceName(), definition.tableName(), field, kind, detail));
        }
    }

    @SuppressWarnings("unchecked")
    private static <T> List<T> list(Map<String, Object> planned, String name) {
        return (List<T>) planned.get(name);
    }
}
