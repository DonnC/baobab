package com.baobab.core.generator;

import com.baobab.core.metadata.BFieldDefinition;
import com.baobab.core.metadata.BResourceDefinition;
import com.baobab.core.metadata.BFieldType;
import com.baobab.core.metadata.FieldStorage;
import freemarker.template.Configuration;
import freemarker.template.Template;
import lombok.Builder;
import lombok.Data;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.io.FileWriter;
import java.io.Writer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
@Slf4j
public class BaobabGeneratorService {

    private final Configuration freemarkerConfig;
    private final BaobabMigrationService migrationService;

    @Value("${baobab.project.root:.}")
    private String projectRoot;

    public void generate(BResourceDefinition definition, String basePackage, String moduleName) throws Exception {
        Map<String, Object> model = prepareModel(definition, basePackage);
        String moduleRoot = findModulePath(moduleName);

        // 1. Generate _Document.java (Private)
        generateFile(model, "_Document.ftl",
                Paths.get(moduleRoot, "src/main/java", packageToPath(basePackage), "model",
                        "_" + definition.resourceName() + ".java"));

        // 2. Generate Document.java (Public - if missing)
        Path publicPath = Paths.get(moduleRoot, "src/main/java", packageToPath(basePackage), "model",
                definition.resourceName() + ".java");
        if (!Files.exists(publicPath)) {
            generateFile(model, "Document.ftl", publicPath);
        }

        // 3. Generate _Service.java (Private)
        generateFile(model, "_Service.ftl",
                Paths.get(moduleRoot, "src/main/java", packageToPath(basePackage), "service",
                        "_" + definition.resourceName() + "Service.java"));

        // 4. Generate Service.java (Public - if missing)
        Path publicServicePath = Paths.get(moduleRoot, "src/main/java", packageToPath(basePackage), "service",
                definition.resourceName() + "Service.java");
        if (!Files.exists(publicServicePath)) {
            generateFile(model, "Service.ftl", publicServicePath);
        }

        // 5. Generate Liquibase Changelog
        String timestamp = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMddHHmmss"));
        String changelogFileName = timestamp + "_sync_" + definition.resourceName().toLowerCase() + ".xml";
        Path changelogPath = Paths.get(moduleRoot, "src/main/resources/db/changelog/updates", changelogFileName);

        generateFile(model, "Changelog.ftl", changelogPath);

        // 6. Trigger Live Migration
        migrationService.executeMigration(changelogPath.toString());
    }

    public void createModule(String moduleName, String basePackage) throws Exception {
        String moduleRoot = findModulePath(moduleName);
        Files.createDirectories(Paths.get(moduleRoot, "src/main/java", packageToPath(basePackage), "model"));
        Files.createDirectories(Paths.get(moduleRoot, "src/main/java", packageToPath(basePackage), "service"));
        Files.createDirectories(Paths.get(moduleRoot, "src/main/resources/db/changelog/updates"));
        Files.createDirectories(Paths.get(moduleRoot, "src/main/resources/metadata"));

        // Create an empty module descriptor
        String moduleMetadata = "{\n  \"name\": \"" + moduleName + "\",\n  \"base_package\": \"" + basePackage
                + "\"\n}";
        Files.writeString(Paths.get(moduleRoot, "src/main/resources/baobab-module.json"), moduleMetadata);

        log.info("Initialized module structure for {} at {}", moduleName, moduleRoot);
    }

    private List<FieldModel> detectNewFields(BResourceDefinition definition,
            List<Map<String, Object>> existingColumns) {
        if (existingColumns == null || existingColumns.isEmpty()) {
            return definition.fields().stream().map(this::mapField).collect(Collectors.toList());
        }
        List<String> currentColumnNames = existingColumns.stream()
                .map(row -> (String) row.get("column_name"))
                .collect(Collectors.toList());

        return definition.fields().stream()
                .filter(f -> !currentColumnNames.contains(f.fieldname().toLowerCase()))
                .map(this::mapField)
                .collect(Collectors.toList());
    }

    private List<String> detectRetiredFields(BResourceDefinition definition,
            List<Map<String, Object>> existingColumns) {
        if (existingColumns == null || existingColumns.isEmpty())
            return List.of();

        List<String> currentFieldNames = definition.fields().stream()
                .map(com.baobab.core.metadata.BFieldDefinition::fieldname)
                .map(String::toLowerCase)
                .collect(Collectors.toList());

        // System columns to ignore
        List<String> systemColumns = List.of("id", "name", "tenant_id", "owner", "created_at", "modified_at",
                "created_by", "modified_by", "docstatus", "version", "additional_data");

        return existingColumns.stream()
                .map(row -> (String) row.get("column_name"))
                .filter(col -> !currentFieldNames.contains(col))
                .filter(col -> !systemColumns.contains(col))
                .filter(col -> !col.startsWith("__del_")) // Ignore already retired columns
                .collect(Collectors.toList());
    }

    private List<Map<String, Object>> getExistingDbColumns(String tableName) {
        try {
            String sql = "SELECT column_name FROM information_schema.columns WHERE table_name = ? AND table_schema = 'public'";
            return com.baobab.core.Baobab.db().sql(null, sql, List.of(tableName),
                    com.baobab.core.persistence.RawSqlMode.PRIVILEGED);
        } catch (Exception e) {
            log.warn("Failed to read schema columns for {}: {}", tableName, e.getMessage());
            return List.of();
        }
    }

    private Map<String, Object> prepareModel(BResourceDefinition definition, String basePackage) {
        Map<String, Object> model = new HashMap<>();
        model.put("basePackage", basePackage);
        model.put("className", definition.resourceName());
        model.put("name", definition.resourceName());
        model.put("tableName", definition.tableName());
        model.put("timestamp", LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMddHHmmss")));
        model.put("documentBaseImport",
                definition.tenantScoped() ? "com.baobab.core.document.OrgDocument"
                        : "com.baobab.core.document.BaobabDocument");
        model.put("documentBaseClass", definition.tenantScoped() ? "OrgDocument" : "BaobabDocument");

        List<Map<String, Object>> existingColumns = getExistingDbColumns(definition.tableName());

        model.put("fields", definition.fields().stream().map(this::mapField).toList());

        List<FieldModel> newFields = detectNewFields(definition, existingColumns);
        model.put("newFields", newFields);

        List<String> retiredFields = detectRetiredFields(definition, existingColumns);
        model.put("retiredFields", retiredFields);

        return model;
    }

    private FieldModel mapField(BFieldDefinition field) {
        String javaType;
        String sqlType;

        BFieldType type = field.fieldtype();
        if (type == null)
            type = BFieldType.DATA;

        switch (type) {
            case DATA, SELECT, LINK:
                javaType = "String";
                sqlType = "varchar(255)";
                break;
            case INT:
                javaType = "Integer";
                sqlType = "integer";
                break;
            case CURRENCY:
                javaType = "java.math.BigDecimal";
                sqlType = "decimal(18,2)";
                break;
            case DATE:
                javaType = "java.time.LocalDate";
                sqlType = "date";
                break;
            case DATETIME:
                javaType = "java.time.LocalDateTime";
                sqlType = "timestamp with time zone";
                break;
            case TEXT:
                javaType = "String";
                sqlType = "TEXT";
                break;
            case BOOLEAN:
                javaType = "Boolean";
                sqlType = "boolean";
                break;
            default:
                javaType = "String";
                sqlType = "varchar(255)";
        }

        return FieldModel.builder()
                .fieldName(field.fieldname())
                .propertyName(toCamelCase(field.fieldname()))
                .accessorName(toAccessorName(field.fieldname()))
                .dbColumnName(field.fieldname()) // For now keep same
                .javaType(javaType)
                .sqlType(sqlType)
                .fieldType(type.name())
                .storage(field.storage() != null ? field.storage().name() : "JSONB")
                .dynamicAccessor(type != BFieldType.TABLE && type != BFieldType.LINK
                        && field.storage() == FieldStorage.JSONB)
                .referencedDocType(field.options())
                .options(field.options())
                .build();
    }

    private String toCamelCase(String value) {
        StringBuilder builder = new StringBuilder();
        boolean capitalizeNext = false;
        for (int i = 0; i < value.length(); i++) {
            char current = value.charAt(i);
            if (current == '_') {
                capitalizeNext = true;
                continue;
            }
            if (builder.isEmpty()) {
                builder.append(Character.toLowerCase(current));
                capitalizeNext = false;
                continue;
            }
            if (capitalizeNext) {
                builder.append(Character.toUpperCase(current));
                capitalizeNext = false;
            } else {
                builder.append(current);
            }
        }
        return builder.toString();
    }

    private String toAccessorName(String value) {
        String camel = toCamelCase(value);
        if (camel.isEmpty()) {
            return camel;
        }
        return Character.toUpperCase(camel.charAt(0)) + camel.substring(1);
    }

    private void generateFile(Map<String, Object> model, String templateName, Path targetPath) throws Exception {
        Files.createDirectories(targetPath.getParent());
        Template template = freemarkerConfig.getTemplate(templateName);
        try (Writer writer = new FileWriter(targetPath.toFile())) {
            template.process(model, writer);
        }
        log.info("Generated: {}", targetPath);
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
        private String referencedDocType;
        private String options;
    }
}
