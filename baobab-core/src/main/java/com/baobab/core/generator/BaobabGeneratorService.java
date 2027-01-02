package com.baobab.core.generator;

import com.baobab.core.metadata.BIndexDefinition;
import com.baobab.core.metadata.BTreeSettings;

import com.baobab.core.exception.BaobabConfigurationException;
import com.baobab.core.metadata.BFieldDefinition;
import com.baobab.core.metadata.BFieldType;
import com.baobab.core.metadata.BResourceDefinition;
import com.baobab.core.metadata.BResourceRegistry;
import com.baobab.core.metadata.BaobabSearchFields;
import com.baobab.core.metadata.FieldStorage;
import com.baobab.core.persistence.BaobabSqlDialect;
import freemarker.template.Configuration;
import freemarker.template.Template;
import java.io.IOException;
import java.util.HashSet;
import java.util.TreeSet;
import java.util.LinkedHashMap;
import lombok.Builder;
import lombok.Data;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.io.FileWriter;
import java.io.Writer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

import static com.baobab.core.utils.BaobabTextUtils.toCamelCase;

@Service
@RequiredArgsConstructor
@Slf4j
public class BaobabGeneratorService {

    /** Length of the varchar column behind Data, Select and plain Link fields; saves check it. */
    public static final int VARCHAR_LENGTH = 255;


    /** Where Baobab's own documents' classes go. */
    private static final String CORE_MODULE = "baobab-core";
    private static final String CORE_PACKAGE = "com.baobab.core";

    private final Configuration freemarkerConfig;
    private final BaobabMigrationService migrationService;
    private final BResourceRegistry resourceRegistry;

    @Value("${baobab.project.root:.}")
    private String projectRoot;

    private BaobabSourceWrites sourceWrites = BaobabSourceWrites.NONE;

    @Autowired(required = false)
    public void setSourceWrites(BaobabSourceWrites sourceWrites) {
        this.sourceWrites = sourceWrites == null ? BaobabSourceWrites.NONE : sourceWrites;
    }

    /**
     * Writes one of Baobab's own documents' classes into baobab-core: {@code document/_X.java} every time, and
     * {@code document/X.java} when it is missing. Core documents have no service class, and their tables are built
     * from their definitions at start, so nothing else is written. Used when a contributor saves a core document.
     */
    public void generateCoreDocument(BResourceDefinition definition) throws Exception {
        Map<String, Object> model = prepareModel(definition, CORE_PACKAGE, SchemaSyncOptions.codegen());
        Path documents = Paths.get(findModulePath(CORE_MODULE), "src/main/java", packageToPath(CORE_PACKAGE), "document");
        generateSource(model, "_Document.ftl", documents.resolve("_" + definition.resourceName() + ".java"));
        Path publicPath = documents.resolve(definition.resourceName() + ".java");
        if (!Files.exists(publicPath)) {
            generateSource(model, "Document.ftl", publicPath);
        }
    }

    public void generate(BResourceDefinition definition, String basePackage, String moduleName) throws Exception {
        Map<String, Object> model = prepareModel(definition, basePackage, SchemaSyncOptions.codegen());
        String moduleRoot = findModulePath(moduleName);

        // 1. Generate _Document.java (Private)
        generateSource(model, "_Document.ftl",
                Paths.get(moduleRoot, "src/main/java", packageToPath(basePackage), "document",
                        "_" + definition.resourceName() + ".java"));

        // 2. Generate Document.java (Public - if missing)
        Path publicPath = Paths.get(moduleRoot, "src/main/java", packageToPath(basePackage), "document",
                definition.resourceName() + ".java");
        if (!Files.exists(publicPath)) {
            generateSource(model, "Document.ftl", publicPath);
        }

        Path servicePath = Paths.get(moduleRoot, "src/main/java", packageToPath(basePackage), "service",
                definition.resourceName() + "Service.java");
        if (!Files.exists(servicePath)) {
            generateSource(model, "Service.ftl", servicePath);
        }

        // 3. Generate a Liquibase changelog, only when the table differs from the definition. Startup schema sync
        // builds every table from its definition, so a file that would change nothing is noise in the app.
        if (!changesTable(model)) {
            return;
        }
        String timestamp = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMddHHmmss"));
        String changelogFileName = timestamp + "_sync_" + definition.resourceName().toLowerCase() + ".xml";
        Path changelogPath = Paths.get(moduleRoot, "src/main/resources/db/changelog/updates", changelogFileName);

        generateSource(model, "Changelog.ftl", changelogPath);

        // 4. Trigger Live Migration
        migrationService.executeMigration(changelogPath.toString());
    }

    /** Whether the changelog for {@code model} would change the table: create it, or add, retype or retire columns. */
    private static boolean changesTable(Map<String, Object> model) {
        return !Boolean.TRUE.equals(model.get("tableExists"))
                || !((List<?>) model.get("newFields")).isEmpty()
                || !((List<?>) model.get("retypedFields")).isEmpty()
                || !((List<?>) model.get("rescaledFields")).isEmpty()
                || !((List<?>) model.get("retiredFields")).isEmpty()
                || (Boolean.TRUE.equals(model.get("includeForeignKeys"))
                    && (!((List<?>) model.get("linkForeignKeys")).isEmpty() || Boolean.TRUE.equals(model.get("childForeignKeyMissing"))));
    }

    /** Brings the document's table in line with its definition; returns whether anything had to run. */
    public boolean syncSchema(BResourceDefinition definition, Path bootstrapRoot, SchemaSyncOptions options) {
        Objects.requireNonNull(definition, "definition must not be null");
        Objects.requireNonNull(bootstrapRoot, "bootstrapRoot must not be null");
        Objects.requireNonNull(options, "options must not be null");
        if (definition.virtualDocument()) {
            log.debug("Skipping runtime schema sync for virtual document {}", definition.resourceName());
            return false;
        }
        try {
            String changelogName = options.getFilePrefix() + "_" + definition.resourceName().toLowerCase() + ".xml";
            // Same definition, same options and same template as the last successful run: the table
            // already matches, so skip reading its structure and generating the changelog again.
            String inputsKey = "inputs/" + changelogName;
            // A child's columns also depend on which parents name it, so they are part of the inputs.
            // Whether trigram search indexes can be built is an input too, so adding pg_trgm later builds them.
            // The index rules are an input as well: raise INDEX_RULES whenever planBaseIndexes changes, so tables
            // that already match their definition are checked once more and get the new indexes.
            String inputs = definition + "|" + options + "|" + parentsOf(definition) + "|" + changelogTemplate()
                    + "|trigram=" + migrationService.trigramAvailable() + "|indexes=" + INDEX_RULES;
            if (!migrationService.needsResync(definition.tableName()) && migrationService.alreadyApplied(inputsKey, inputs)) {
                return false;
            }
            Files.createDirectories(bootstrapRoot);
            Map<String, Object> model = prepareModel(definition, options.getBasePackage(), options);
            Path changelogPath = bootstrapRoot.resolve(changelogName);
            generateFile(model, "Changelog.ftl", changelogPath);
            // The generated file reflects the definition and the table as it is now, so the same
            // content means there is nothing to change.
            boolean applied = migrationService.executeMigrationIfChanged(
                    "runtime/" + changelogName, changelogPath.toString());
            // Only a real sync removes indexes no longer wanted; planning (the read-only schema check) never does.
            for (Object stale : (List<?>) model.get("staleIndexes")) {
                migrationService.dropIndex((String) stale);
            }
            // A unique index held back by duplicate values is tried again on the next sync, once they are fixed.
            List<?> waiting = (List<?>) model.get("waitingIndexes");
            if (waiting.isEmpty()) {
                migrationService.markApplied(inputsKey, inputs);
            } else {
                log.warn("{}: {} must be unique, but existing records share a value. Saves refuse new duplicates, and the"
                        + " unique index is added once the duplicates are fixed.", definition.resourceName(), waiting);
            }
            return applied;
        } catch (Exception exception) {
            throw new BaobabConfigurationException(
                    "Failed to sync schema for " + definition.resourceName(),
                    exception);
        }
    }

    /** What a sync of this document would change now, by the names the changelog template uses. Changes nothing. */
    Map<String, Object> plannedChanges(BResourceDefinition definition) {
        return prepareModel(definition, "", SchemaSyncOptions.everything());
    }

    private volatile String changelogTemplate;

    /** The changelog template's source, so a framework release that changes it regenerates every table. */
    private String changelogTemplate() throws IOException {
        if (changelogTemplate == null) {
            changelogTemplate = freemarkerConfig.getTemplate("Changelog.ftl").toString();
        }
        return changelogTemplate;
    }

    public void createModule(String moduleName, String basePackage) throws Exception {
        String moduleRoot = findModulePath(moduleName);
        Files.createDirectories(Paths.get(moduleRoot, "src/main/java", packageToPath(basePackage), "document"));
        Files.createDirectories(Paths.get(moduleRoot, "src/main/java", packageToPath(basePackage), "service"));
        Files.createDirectories(Paths.get(moduleRoot, "src/main/resources/db/changelog/updates"));
        Files.createDirectories(Paths.get(moduleRoot, "src/main/resources/metadata"));

        // Create an empty module descriptor
        String moduleMetadata = "{\n  \"name\": \"" + moduleName + "\",\n  \"base_package\": \"" + basePackage
                + "\"\n}";
        Files.writeString(Paths.get(moduleRoot, "src/main/resources/baobab-module.json"), moduleMetadata);

        log.info("Initialized module structure for {} at {}", moduleName, moduleRoot);
    }

    private List<FieldModel> detectNewFields(
            BResourceDefinition definition,
            List<String> existingColumns,
            ChildRelationModel childRelation) {
        List<FieldModel> relationAwareFields = new ArrayList<>(
                definition.fields().stream()
                        .filter(this::isSchemaColumnField)
                        .map(field -> mapField(definition, field))
                        .toList());
        if (childRelation != null) {
            relationAwareFields.add(relationSystemField("parent_id", "uuid"));
            relationAwareFields.add(relationSystemField("parenttype", "varchar(140)"));
            relationAwareFields.add(relationSystemField("parentfield", "varchar(140)"));
            relationAwareFields.add(relationSystemField("idx", "integer"));
        }
        if (definition.isTree()) {
            relationAwareFields.add(relationSystemField(BTreeSettings.PATH_COLUMN, "varchar(" + BTreeSettings.PATH_LENGTH + ")"));
            relationAwareFields.add(relationSystemField(BTreeSettings.DEPTH_COLUMN, "integer"));
        }
        if (existingColumns == null || existingColumns.isEmpty()) {
            return relationAwareFields;
        }
        return relationAwareFields.stream()
                .filter(field -> !existingColumns.contains(field.getDbColumnName().toLowerCase()))
                .toList();
    }

    private List<FieldModel> detectRetypedFields(BResourceDefinition definition, List<String> existingColumns) {
        if (existingColumns == null || existingColumns.isEmpty()) {
            return List.of();
        }
        Map<String, String> existingTypes = migrationService.getExistingColumnTypes(definition.tableName());
        return definition.fields().stream()
                .filter(this::isSchemaColumnField)
                .map(field -> mapField(definition, field))
                .filter(field -> {
                    String current = existingTypes.get(field.getDbColumnName().toLowerCase());
                    String wanted = BaobabMigrationService.typeFamily(field.getSqlType());
                    return current != null && !"other".equals(current) && !current.equals(wanted);
                })
                .toList();
    }

    /**
     * Decimal columns whose decimal places changed: altered in place, keeping their values (more places add zeros,
     * fewer round), unlike a change of type, which starts a new column.
     */
    private List<FieldModel> detectRescaledFields(BResourceDefinition definition, List<String> existingColumns, List<FieldModel> retyped) {
        if (existingColumns == null || existingColumns.isEmpty()) return List.of();
        Map<String, Integer> scales = migrationService.getExistingDecimalScales(definition.tableName());
        Set<String> retypedColumns = retyped.stream().map(FieldModel::getDbColumnName).collect(Collectors.toSet());
        return definition.fields().stream()
                .filter(this::isSchemaColumnField)
                .filter(field -> field.fieldtype().keepsDecimals())
                .map(field -> Map.entry(field, mapField(definition, field)))
                .filter(entry -> !retypedColumns.contains(entry.getValue().getDbColumnName()))
                .filter(entry -> {
                    Integer current = scales.get(entry.getValue().getDbColumnName().toLowerCase(Locale.ROOT));
                    return current != null && current != entry.getKey().decimals();
                })
                .map(Map.Entry::getValue)
                .toList();
    }

    private List<String> detectRetiredFields(BResourceDefinition definition,
            List<String> existingColumns) {
        if (existingColumns == null || existingColumns.isEmpty())
            return List.of();

        List<String> currentFieldNames = definition.fields().stream()
                .filter(this::isSchemaColumnField)
                .map(BFieldDefinition::fieldname)
                .map(String::toLowerCase)
                .collect(Collectors.toList());

        // System columns to ignore
        List<String> systemColumns = List.of("id", "name", "tenant_id", "owner", "created_at", "modified_at",
                "created_by", "modified_by", "docstatus", "version", "additional_data",
                "parent_id", "parenttype", "parentfield", "idx", BTreeSettings.PATH_COLUMN, BTreeSettings.DEPTH_COLUMN);

        return existingColumns.stream()
                .filter(col -> !currentFieldNames.contains(col))
                .filter(col -> !systemColumns.contains(col))
                .filter(col -> !col.startsWith("__del_")) // Ignore already retired columns
                .collect(Collectors.toList());
    }

    private Map<String, Object> prepareModel(
            BResourceDefinition definition,
            String basePackage,
            SchemaSyncOptions options) {
        Map<String, Object> model = new HashMap<>();
        model.put("basePackage", basePackage);
        model.put("className", definition.resourceName());
        model.put("name", definition.resourceName());
        model.put("tableName", definition.tableName());
        model.put("timestamp", LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMddHHmmss")));
        model.put("retypeStamp", LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMddHHmmssSSS")));
        model.put("changeSetPrefix", options.getChangeSetPrefix() + "-" + definition.resourceName().toLowerCase());
        model.put("syncChangeSetRunOnChange", options.isRunOnChange());
        model.put("includeInitChangeSet", options.isIncludeInitChangeSet());
        model.put("includeForeignKeys", options.isIncludeForeignKeys());
        model.put("additionalDataSqlType", jsonPayloadSqlType());
        model.put("documentBaseImport", "com.baobab.core.document.BaobabDocument");
        model.put("documentBaseClass", "BaobabDocument");

        List<String> existingColumns = migrationService.getExistingColumns(definition.tableName());
        model.put("tableExists", !existingColumns.isEmpty());
        // A field whose type changed keeps its old column aside (data kept, as for a removed field) and gets
        // a new one of the right type, so saves never meet a column of the wrong type.
        List<FieldModel> retypedFields = detectRetypedFields(definition, existingColumns);
        model.put("retypedFields", retypedFields);
        model.put("rescaledFields", detectRescaledFields(definition, existingColumns, retypedFields));
        Set<String> existingForeignKeys = migrationService.getExistingForeignKeys(definition.tableName());
        ChildRelationModel childRelation = detectChildRelation(definition).orElse(null);
        model.put("childRelation", childRelation);

        List<FieldModel> fieldModels = definition.fields().stream().map(field -> mapField(definition, field)).toList();
        model.put("fields", fieldModels);
        model.put("imports", documentImports(basePackage, fieldModels));

        List<FieldModel> newFields = detectNewFields(definition, existingColumns, childRelation);
        model.put("newFields", newFields);
        // A path prefix is estimated badly with the default statistics, and PostgreSQL then scans the table.
        model.put("treeStatistics", definition.isTree() && newFields.stream()
                .anyMatch(field -> BTreeSettings.PATH_COLUMN.equals(field.getDbColumnName())));
        model.put("linkForeignKeys", definition.fields().stream()
                .filter(this::isManagedLinkField)
                .filter(field -> field.options() != null && !field.options().isBlank())
                .map(field -> ForeignKeyModel.builder()
                        .constraintName(foreignKeyName(definition.resourceName(), field.fieldname()))
                        .baseTableName(definition.tableName())
                        .baseColumnName(field.fieldname())
                        .referencedTableName(metadata().getRequired(field.options()).tableName())
                        .cascadeDelete(false)
                        .build())
                .filter(foreignKey -> !existingForeignKeys.contains(foreignKey.getConstraintName().toLowerCase()))
                .toList());
        model.put("childForeignKeyMissing",
                childRelation != null && childRelation.getParentTableName() != null
                        && !existingForeignKeys.contains(childRelationForeignKeyName(definition.resourceName()).toLowerCase()));

        List<String> retiredFields = detectRetiredFields(definition, existingColumns);
        model.put("retiredFields", retiredFields);

        List<String> dropIndexes = new ArrayList<>();
        List<IndexModel> createIndexes = new ArrayList<>();
        model.put("waitingIndexes", options.isIncludeIndexes()
                ? planFieldIndexes(definition, existingColumns, retypedFields, dropIndexes, createIndexes) : List.of());
        model.put("dropIndexes", dropIndexes);
        model.put("createIndexes", createIndexes);
        List<String> staleIndexes = new ArrayList<>();
        model.put("baseIndexes", options.isIncludeIndexes() ? planBaseIndexes(definition, childRelation, staleIndexes) : List.of());
        model.put("staleIndexes", staleIndexes);

        return model;
    }

    /** Indexes every table gets whatever its fields: rows by their record, and the newest-first list order. */
    static final String BASE_INDEX_PREFIX = "bidx_";

    /** The version of the rules in {@link #planBaseIndexes}; part of the sync inputs, so a change reaches every table. */
    static final int INDEX_RULES = 9;

    /**
     * The indexes every list and table-row read needs: {@code (parent_id, parentfield, idx)} on table rows, so a
     * record's rows load without scanning every row of the type, and {@code ([tenant_id,] modified_at, created_at)},
     * which serves the newest-first default order (read backwards) with a short stop at the page size.
     * Only missing ones are returned; on PostgreSQL they are built without blocking writes. Search indexes no longer
     * wanted go into {@code stale}, for the sync to drop.
     */
    private List<IndexModel> planBaseIndexes(BResourceDefinition definition, ChildRelationModel childRelation, List<String> stale) {
        Set<String> existing = migrationService.getExistingIndexes(definition.tableName());
        List<IndexModel> wanted = new ArrayList<>();
        if (childRelation != null) {
            wanted.add(IndexModel.builder().indexName(baseIndexName(definition.resourceName(), "parent"))
                    .column("parent_id").columns(List.of("parent_id", "parentfield", "idx")).build());
        }
        wanted.add(IndexModel.builder().indexName(baseIndexName(definition.resourceName(), "recent"))
                .column("modified_at")
                .columns(definition.tenantScoped() ? List.of("tenant_id", "modified_at", "created_at")
                        : List.of("modified_at", "created_at"))
                .build());
        if (definition.isTree()) {
            // One page of a record's children in tree order, read from the index alone; and everything under a record,
            // where the path index serves "starts with" on PostgreSQL too.
            String parent = definition.tree().parentField().toLowerCase(Locale.ROOT);
            String order = BTreeSettings.childOrderColumn(definition).toLowerCase(Locale.ROOT);
            List<String> child = new ArrayList<>();
            if (definition.tenantScoped()) child.add("tenant_id");
            child.addAll(List.of(parent, order, "modified_at", "created_at"));
            wanted.add(IndexModel.builder().indexName(baseIndexName(definition.resourceName(), "tchild_" + order)).column(parent)
                    .columns(child.stream().distinct().toList()).build());
            wanted.add(IndexModel.builder().indexName(baseIndexName(definition.resourceName(), "tpath"))
                    .column(BTreeSettings.PATH_COLUMN).pgOpclass("varchar_pattern_ops")
                    .columns(definition.tenantScoped() ? List.of("tenant_id", BTreeSettings.PATH_COLUMN) : List.of(BTreeSettings.PATH_COLUMN))
                    .build());
        }
        boolean searched = BaobabSearchFields.searched(definition, childRelation != null);
        // Existing search indexes are kept even when pg_trgm cannot be used now (off the search path, or the check
        // failed): they still serve searches. Whether it can be used only decides what is built.
        Set<String> keepSearch = new HashSet<>();
        if (searched) {
            boolean trigram = migrationService.trigramAvailable();
            searchedColumns(definition).forEach((column, expression) -> {
                // Values in extra data get "searchx_", so a field moved to its own column gets a new index, not the old one.
                String name = baseIndexName(definition.resourceName(), (expression == null ? "search_" : "searchx_") + column);
                keepSearch.add(name);
                if (trigram) {
                    wanted.add(IndexModel.builder().indexName(name).column(column).columns(List.of(column))
                            .expression(expression).trigram(true).build());
                }
            });
        }
        if (searched) {
            // A search matching a dropdown's wording becomes an exact match on its values: an ordinary index serves it.
            // A field already indexed has the same (tenant_id, column) index, so it needs no second one.
            BaobabSearchFields.selects(definition).stream().limit(BaobabSearchFields.MAX)
                    .filter(field -> !field.indexed() && !field.unique())
                    .map(field -> mapField(definition, field).getDbColumnName().toLowerCase(Locale.ROOT))
                    .forEach(column -> wanted.add(IndexModel.builder()
                            .indexName(baseIndexName(definition.resourceName(), "sel_" + column)).column(column)
                            .columns(definition.tenantScoped() ? List.of("tenant_id", column) : List.of(column)).build()));
        }
        // Search indexes no longer wanted (the field left the list, or the type became rows or a log) cost every write.
        Set<String> keep = wanted.stream().map(IndexModel::getIndexName).collect(Collectors.toSet());
        keep.addAll(keepSearch);
        String own = BASE_INDEX_PREFIX + definition.resourceName().toLowerCase(Locale.ROOT) + "_";
        existing.stream().filter(name -> (name.startsWith(own + "search_") || name.startsWith(own + "searchx_") || name.startsWith(own + "sel_")
                        || name.equals(baseIndexName(definition.resourceName(), "tparent")) || name.equals(baseIndexName(definition.resourceName(), "tpath"))
                        || name.startsWith(own + "tchild_"))
                        && !keep.contains(name))
                .forEach(stale::add);
        return wanted.stream().filter(index -> !existing.contains(index.getIndexName())).toList();
    }

    /**
     * What "contains" searches read, by the column (or fieldname) each index is named after: {@code null} for a real
     * column, or the PostgreSQL expression for a name kept in extra data, written as the search writes it.
     */
    private Map<String, String> searchedColumns(BResourceDefinition definition) {
        Map<String, String> columns = new LinkedHashMap<>();
        for (String name : BaobabSearchFields.of(definition)) {
            BFieldDefinition field = definition.fields().stream().filter(candidate -> candidate.fieldname().equals(name)).findFirst().orElse(null);
            if (field == null) {
                columns.put(name, null);
            } else if (BaobabSearchFields.nameInExtraData(field)) {
                columns.put(name.toLowerCase(Locale.ROOT),
                        "(" + BaobabSqlDialect.POSTGRESQL.jsonTextExpression(null, field.fieldname()) + ")");
            } else {
                columns.put(mapField(definition, field).getDbColumnName().toLowerCase(Locale.ROOT), null);
            }
        }
        return columns;
    }

    static String baseIndexName(String resourceName, String purpose) {
        String name = BASE_INDEX_PREFIX + resourceName.toLowerCase(Locale.ROOT) + "_" + purpose;
        if (name.length() <= MAX_INDEX_NAME_LENGTH) {
            return name;
        }
        String hash = Integer.toHexString(name.hashCode() & 0x7fffffff);
        return name.substring(0, MAX_INDEX_NAME_LENGTH - hash.length() - 1) + "_" + hash;
    }

    /** Index names schema sync owns start with these; other indexes on the table are never touched. */
    static final String FIELD_INDEX_PREFIX = "fidx_";
    static final String UNIQUE_FIELD_INDEX_PREFIX = "fuq_";
    /** Indexes a document type declares over several fields; see {@link com.baobab.core.metadata.BIndexDefinition}. */
    static final String COMPOSITE_INDEX_PREFIX = "cidx_";
    private static final int MAX_INDEX_NAME_LENGTH = 63;

    /**
     * Fills {@code drops} and {@code creates} so the table's field indexes match the {@code indexed} and
     * {@code unique} flags of its physical columns. Tenant-scoped documents index {@code (tenant_id, column)},
     * so uniqueness holds per tenant. Returns the columns whose unique index is held back because existing records
     * already share a value; saves still refuse new duplicates, and the next sync tries again.
     */
    private List<String> planFieldIndexes(BResourceDefinition definition, List<String> existingColumns,
            List<FieldModel> retypedFields, List<String> drops, List<IndexModel> creates) {
        Set<String> existing = migrationService.getExistingIndexes(definition.tableName());
        Set<String> retyped = retypedFields.stream()
                .map(field -> field.getDbColumnName().toLowerCase(Locale.ROOT))
                .collect(Collectors.toSet());
        Map<String, IndexModel> wanted = new LinkedHashMap<>();
        for (BFieldDefinition field : definition.fields()) {
            if (effectiveStorage(field) != FieldStorage.PHYSICAL || !(field.unique() || field.indexed())) {
                continue;
            }
            FieldModel column = mapField(definition, field);
            String columnName = column.getDbColumnName().toLowerCase(Locale.ROOT);
            // An indexed Link also serves "records of these units, newest first" (record scopes, filtered lists) from
            // the index alone, so it carries the list order; its own name lets existing tables move to it.
            boolean recent = field.fieldtype() == BFieldType.LINK && !field.unique();
            String indexName = fieldIndexName(definition.resourceName(), recent ? columnName + "_r" : columnName, field.unique());
            boolean text = "text".equals(BaobabMigrationService.typeFamily(column.getSqlType()));
            List<String> columns = new ArrayList<>(definition.tenantScoped() ? List.of("tenant_id", columnName) : List.of(columnName));
            if (recent) columns.addAll(List.of("modified_at", "created_at"));
            wanted.put(indexName, IndexModel.builder()
                    .indexName(indexName)
                    .column(columnName)
                    .columns(columns)
                    .unique(field.unique())
                    .clearBlanks(field.unique() && text)
                    .build());
        }
        // Declared indexes over several fields, in their order, after the workspace.
        for (BIndexDefinition declared : definition.indexes()) {
            List<String> columns = new ArrayList<>(definition.tenantScoped() ? List.of("tenant_id") : List.of());
            for (String name : declared.fields()) {
                BFieldDefinition field = definition.getRequiredField(name);
                if (effectiveStorage(field) != FieldStorage.PHYSICAL || field.fieldtype() == BFieldType.TABLE) {
                    throw new BaobabConfigurationException(definition.resourceName()
                            + ": the index on " + declared.fields() + " names " + name
                            + ", which is not stored in its own column; only such fields can be indexed");
                }
                columns.add(mapField(definition, field).getDbColumnName().toLowerCase(Locale.ROOT));
            }
            List<String> own = columns.subList(definition.tenantScoped() ? 1 : 0, columns.size());
            String indexName = compositeIndexName(definition.resourceName(), own);
            wanted.put(indexName, IndexModel.builder().indexName(indexName).column(own.get(0)).columns(columns).build());
        }
        for (String name : existing) {
            boolean managed = name.startsWith(FIELD_INDEX_PREFIX) || name.startsWith(UNIQUE_FIELD_INDEX_PREFIX)
                    || name.startsWith(COMPOSITE_INDEX_PREFIX);
            IndexModel keep = wanted.get(name);
            if (managed && (keep == null || touches(keep, retyped))) {
                drops.add(name);
            }
        }
        List<String> waiting = new ArrayList<>();
        for (IndexModel index : wanted.values()) {
            boolean columnHasRows = existingColumns.contains(index.getColumn()) && !retyped.contains(index.getColumn());
            if (existing.contains(index.getIndexName()) && !touches(index, retyped)) {
                continue;
            }
            if (index.isUnique() && columnHasRows && migrationService.hasDuplicateValues(
                    definition.tableName(), index.getColumn(), definition.tenantScoped(), index.isClearBlanks())) {
                waiting.add(index.getColumn());
                continue;
            }
            creates.add(index);
        }
        return waiting;
    }

    /** Whether any column of {@code index} changed type, so it must be built again. */
    private static boolean touches(IndexModel index, Set<String> retyped) {
        return index.getColumns() != null && index.getColumns().stream().anyMatch(retyped::contains);
    }

    /** {@code cidx_<document>_<column>_<column>…}, shortened with a hash past 63 characters. */
    static String compositeIndexName(String resourceName, List<String> columns) {
        String name = COMPOSITE_INDEX_PREFIX + resourceName.toLowerCase(Locale.ROOT) + "_" + String.join("_", columns);
        if (name.length() <= MAX_INDEX_NAME_LENGTH) {
            return name;
        }
        String hash = Integer.toHexString(name.hashCode() & 0x7fffffff);
        return name.substring(0, MAX_INDEX_NAME_LENGTH - hash.length() - 1) + "_" + hash;
    }

    /** {@code fuq_<document>_<column>} or {@code fidx_<document>_<column>}, shortened with a hash past 63 characters. */
    static String fieldIndexName(String resourceName, String column, boolean unique) {
        String name = (unique ? UNIQUE_FIELD_INDEX_PREFIX : FIELD_INDEX_PREFIX)
                + resourceName.toLowerCase(Locale.ROOT) + "_" + column.toLowerCase(Locale.ROOT);
        if (name.length() <= MAX_INDEX_NAME_LENGTH) {
            return name;
        }
        String hash = Integer.toHexString(name.hashCode() & 0x7fffffff);
        return name.substring(0, MAX_INDEX_NAME_LENGTH - hash.length() - 1) + "_" + hash;
    }

    private FieldModel mapField(BResourceDefinition ownerDefinition, BFieldDefinition field) {
        String javaType;
        String sqlType;

        BFieldType type = field.fieldtype();
        if (type == null)
            type = BFieldType.DATA;

        boolean managedLink = type == BFieldType.LINK && isManagedLinkField(field);

        switch (type) {
            case DATA, SELECT:
                javaType = "String";
                sqlType = "varchar(" + VARCHAR_LENGTH + ")";
                break;
            case LINK:
                javaType = managedLink ? "UUID" : "String";
                sqlType = managedLink ? "uuid" : "varchar(" + VARCHAR_LENGTH + ")";
                break;
            case INT:
                javaType = "Integer";
                sqlType = "integer";
                break;
            case DURATION:
                javaType = "Long";
                sqlType = "bigint";
                break;
            case FLOAT, CURRENCY, PERCENT:
                javaType = "BigDecimal";
                // Sixteen whole digits whatever the decimal places: decimal(18,2) by default, decimal(22,6) for 6.
                sqlType = "decimal(" + (16 + field.decimals()) + "," + field.decimals() + ")";
                break;
            case DATE:
                javaType = "LocalDate";
                sqlType = "date";
                break;
            case DATETIME:
                javaType = ownerDefinition.coreDocument() ? "Instant" : "LocalDateTime";
                sqlType = "timestamp with time zone";
                break;
            case TEXT, SECRET:
                javaType = "String";
                sqlType = "TEXT";
                break;
            case MULTISELECT:
                javaType = "List<String>";
                sqlType = "TEXT";
                break;
            case BOOLEAN:
                javaType = "Boolean";
                sqlType = "boolean";
                break;
            default:
                javaType = "String";
                sqlType = "varchar(" + VARCHAR_LENGTH + ")";
        }

        return FieldModel.builder()
                .fieldName(field.fieldname())
                .propertyName(toCamelCase(field.fieldname()))
                .accessorName(toAccessorName(field.fieldname()))
                .dbColumnName(field.fieldname()) // For now keep same
                .javaType(javaType)
                .sqlType(sqlType)
                .fieldType(type.name())
                .storage(effectiveStorage(field).name())
                .dynamicAccessor(type != BFieldType.TABLE && type != BFieldType.LINK
                        && effectiveStorage(field) == FieldStorage.JSONB)
                .referencedDocumentType(referencedDocumentType(ownerDefinition, field, type))
                .managedLink(managedLink)
                .options(field.options())
                .build();
    }

    private String referencedDocumentType(BResourceDefinition ownerDefinition, BFieldDefinition field, BFieldType type) {
        if ((type == BFieldType.LINK || type == BFieldType.TABLE) && field.options() != null && !field.options().isBlank()
                && hasResource(field.options()) && isSameModuleReference(ownerDefinition, definitionFor(field.options()))) {
            return field.options();
        }
        return GENERIC_DOCUMENT;
    }

    private static final String GENERIC_DOCUMENT = "GenericDocument";
    /** The types generated document classes may use, by simple name, and where they come from. */
    private static final Map<String, String> IMPORTABLE = Map.of(
            "BaobabDocument", "com.baobab.core.document.BaobabDocument",
            GENERIC_DOCUMENT, "com.baobab.core.document.GenericDocument",
            "BigDecimal", "java.math.BigDecimal",
            "Instant", "java.time.Instant",
            "LocalDate", "java.time.LocalDate",
            "LocalDateTime", "java.time.LocalDateTime",
            "List", "java.util.List",
            "ArrayList", "java.util.ArrayList",
            "UUID", "java.util.UUID");

    /**
     * The imports a generated document class uses, sorted in one block: only types its fields name, never one from its
     * own package (same-module documents need none), so saving a document type rewrites the file the same way.
     */
    private List<String> documentImports(String basePackage, List<FieldModel> fields) {
        Set<String> used = new HashSet<>(Set.of("BaobabDocument", "lombok.Getter", "lombok.NoArgsConstructor", "lombok.Setter", "lombok.ToString"));
        for (FieldModel field : fields) {
            boolean table = "TABLE".equals(field.getFieldType());
            boolean link = "LINK".equals(field.getFieldType());
            boolean declared = table || link || "PHYSICAL".equals(field.getStorage()) || "SYSTEM".equals(field.getStorage())
                    || field.isDynamicAccessor();
            if (!declared) continue;
            if (table) {
                used.add("List");
                used.add("ArrayList");
                used.add(field.getReferencedDocumentType());
            } else {
                for (String part : field.getJavaType().split("[<>, ]+")) used.add(part);
                if (link) used.add(field.getReferencedDocumentType());
            }
        }
        String ownPackage = basePackage + ".document";
        Set<String> imports = new TreeSet<>();
        for (String name : used) {
            String qualified = name.contains(".") ? name : IMPORTABLE.get(name);
            if (qualified != null && !qualified.substring(0, qualified.lastIndexOf('.')).equals(ownPackage)) imports.add(qualified);
        }
        return List.copyOf(imports);
    }

    private FieldModel relationSystemField(String fieldName, String sqlType) {
        return FieldModel.builder()
                .fieldName(fieldName)
                .propertyName(toCamelCase(fieldName))
                .accessorName(toAccessorName(fieldName))
                .dbColumnName(fieldName)
                .javaType("idx".equals(fieldName) ? "Integer" : "String")
                .sqlType(sqlType)
                .storage(FieldStorage.SYSTEM.name())
                .fieldType(BFieldType.DATA.name())
                .dynamicAccessor(false)
                .build();
    }

    private String toAccessorName(String value) {
        String camel = toCamelCase(value);
        if (camel.isEmpty()) {
            return camel;
        }
        return Character.toUpperCase(camel.charAt(0)) + camel.substring(1);
    }

    /** An app source file: the development loop is told, so it does not restart for the server's own write. */
    private void generateSource(Map<String, Object> model, String templateName, Path targetPath) throws Exception {
        generateFile(model, templateName, targetPath);
        sourceWrites.record(targetPath);
    }

    private void generateFile(Map<String, Object> model, String templateName, Path targetPath) throws Exception {
        Files.createDirectories(targetPath.getParent());
        Template template = freemarkerConfig.getTemplate(templateName);
        try (Writer writer = new FileWriter(targetPath.toFile())) {
            template.process(model, writer);
        }
        log.debug("Generated: {}", targetPath);
    }

    private String packageToPath(String basePackage) {
        return basePackage.replace('.', '/');
    }

    private String findModulePath(String moduleName) {
        // Basic heuristic: check if moduleName folder exists under projectRoot
        Path path = Paths.get(projectRoot, moduleName);
        if (Files.exists(path))
            return path.toString();

        // If not, check if it's in baobab-apps
        path = Paths.get(projectRoot, "baobab-apps", moduleName);
        if (Files.exists(path))
            return path.toString();

        return projectRoot; // Fallback
    }

    private FieldStorage effectiveStorage(BFieldDefinition field) {
        if (field.fieldtype() == BFieldType.MULTISELECT) {
            return FieldStorage.JSONB; // a list has no column of its own
        }
        if (field.storage() != null) {
            return field.storage();
        }
        if (field.fieldtype() == BFieldType.LINK && isManagedLinkField(field)) {
            return FieldStorage.PHYSICAL;
        }
        return FieldStorage.JSONB;
    }

    private boolean isSchemaColumnField(BFieldDefinition field) {
        return effectiveStorage(field) == FieldStorage.PHYSICAL || effectiveStorage(field) == FieldStorage.SYSTEM;
    }

    private String parentsOf(BResourceDefinition definition) {
        if (resourceRegistry == null) {
            return "";
        }
        return resourceRegistry.listAll().stream()
                .flatMap(parent -> parent.fields().stream()
                        .filter(field -> field.fieldtype() == BFieldType.TABLE)
                        .filter(field -> Objects.equals(definition.resourceName(), field.options()))
                        .map(field -> parent.resourceName() + "." + field.fieldname()))
                .sorted()
                .collect(Collectors.joining(","));
    }

    private Optional<ChildRelationModel> detectChildRelation(BResourceDefinition definition) {
        if (resourceRegistry == null) {
            return Optional.empty();
        }
        List<ChildRelationModel> matches = resourceRegistry.listAll().stream()
                .flatMap(parent -> parent.fields().stream()
                        .filter(field -> field.fieldtype() == BFieldType.TABLE)
                        .filter(field -> Objects.equals(definition.resourceName(), field.options()))
                        .map(field -> ChildRelationModel.builder()
                                .parentResourceName(parent.resourceName())
                                .parentTableName(parent.tableName())
                                .parentFieldName(field.fieldname())
                                .build()))
                .toList();
        if (matches.isEmpty()) {
            return Optional.empty();
        }
        if (matches.size() > 1) {
            // A child shared by several parents: rows carry parenttype and parentfield, and deleting a
            // parent removes its rows in code, so it needs the parent columns but no single foreign key.
            return Optional.of(ChildRelationModel.builder().build());
        }
        return Optional.of(matches.get(0));
    }

    private BResourceRegistry metadata() {
        if (resourceRegistry == null) {
            throw new BaobabConfigurationException("BResourceRegistry is required for relation-aware generation");
        }
        return resourceRegistry;
    }

    private boolean isManagedLinkField(BFieldDefinition field) {
        return field.fieldtype() == BFieldType.LINK
                && field.options() != null
                && !field.options().isBlank()
                && hasResource(field.options());
    }

    private boolean hasResource(String resourceName) {
        if (resourceRegistry == null || resourceName == null || resourceName.isBlank()) {
            return false;
        }
        return resourceRegistry.listAll().stream()
                .anyMatch(definition -> Objects.equals(definition.resourceName(), resourceName));
    }

    private BResourceDefinition definitionFor(String resourceName) {
        if (!hasResource(resourceName)) {
            return null;
        }
        return metadata().getRequired(resourceName);
    }

    private boolean isSameModuleReference(BResourceDefinition ownerDefinition, BResourceDefinition referencedDefinition) {
        return ownerDefinition != null
                && referencedDefinition != null
                && Objects.equals(ownerDefinition.module(), referencedDefinition.module());
    }

    private String jsonPayloadSqlType() {
        return "h2".equalsIgnoreCase(migrationService.databaseShortName()) ? "clob" : "jsonb";
    }

    private String foreignKeyName(String resourceName, String fieldName) {
        return "fk_" + resourceName.toLowerCase() + "_" + fieldName;
    }

    private String childRelationForeignKeyName(String resourceName) {
        return "fk_" + resourceName.toLowerCase() + "_parent";
    }

    @Data
    @Builder
    public static class FieldModel {
        private String fieldName;
        private String propertyName;
        private String accessorName;
        private String dbColumnName;
        private String javaType;
        private String sqlType;
        private String storage;
        private String fieldType;
        private boolean dynamicAccessor;
        private String referencedDocumentType;
        private boolean managedLink;
        private String options;
    }

    @Data
    @Builder
    public static class ChildRelationModel {
        private String parentResourceName;
        private String parentTableName;
        private String parentFieldName;
    }

    @Data
    @Builder
    public static class ForeignKeyModel {
        private String constraintName;
        private String baseTableName;
        private String baseColumnName;
        private String referencedTableName;
        private boolean cascadeDelete;
    }

    /** A field index for the changelog template; {@code clearBlanks} stores empty text as NULL first. */
    @Data
    @Builder
    public static class IndexModel {
        private String indexName;
        private String column;
        private List<String> columns;
        private boolean unique;
        private boolean clearBlanks;
        /** A PostgreSQL trigram index on the lower-case value, for "contains" searches. */
        private boolean trigram;
        /** For a trigram index on a value kept in extra data: the expression in place of the column. */
        private String expression;
        /** On PostgreSQL, the operator class for {@code column}, such as {@code varchar_pattern_ops} for "starts with". */
        private String pgOpclass;
    }

    @Data
    @Builder
    public static class SchemaSyncOptions {
        private String basePackage;
        private String changeSetPrefix;
        private String filePrefix;
        private boolean includeInitChangeSet;
        private boolean includeForeignKeys;
        private boolean runOnChange;
        /** Keep field indexes in step with {@code indexed}/{@code unique}. Runtime only, never in app changelogs. */
        private boolean includeIndexes;

        public static SchemaSyncOptions codegen() {
            return SchemaSyncOptions.builder()
                    .basePackage("com.baobab.generated")
                    .changeSetPrefix(LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMddHHmmss")))
                    .filePrefix(LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMddHHmmss")) + "_sync")
                    .includeInitChangeSet(true)
                    .includeForeignKeys(true)
                    .runOnChange(false)
                    .build();
        }

        public static SchemaSyncOptions runtimePrepare() {
            return SchemaSyncOptions.builder()
                    .basePackage("com.baobab.runtime")
                    .changeSetPrefix("runtime-prepare")
                    .filePrefix("runtime_prepare")
                    .includeInitChangeSet(true)
                    .includeForeignKeys(false)
                    .runOnChange(true)
                    .includeIndexes(true)
                    .build();
        }

        /** Columns, indexes and foreign keys together, to compare a table with its definition. */
        static SchemaSyncOptions everything() {
            return SchemaSyncOptions.builder().basePackage("").changeSetPrefix("").filePrefix("")
                    .includeForeignKeys(true).includeIndexes(true).build();
        }

        public static SchemaSyncOptions runtimeRelations() {
            return SchemaSyncOptions.builder()
                    .basePackage("com.baobab.runtime")
                    .changeSetPrefix("runtime-relations")
                    .filePrefix("runtime_relations")
                    .includeInitChangeSet(false)
                    .includeForeignKeys(true)
                    .runOnChange(true)
                    .build();
        }
    }
}
