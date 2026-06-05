package com.baobab.core.generator;

import com.baobab.core.metadata.BFieldDefinition;
import com.baobab.core.metadata.BResourceDefinition;
import com.baobab.core.metadata.BFieldType;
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

        // 3. Generate Liquibase Changelog
        String timestamp = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMddHHmmss"));
        String changelogFileName = timestamp + "_sync_" + definition.resourceName().toLowerCase() + ".xml";
        Path changelogPath = Paths.get(moduleRoot, "src/main/resources/db/changelog/updates", changelogFileName);

        generateFile(model, "Changelog.ftl", changelogPath);

        // 4. Trigger Live Migration
        migrationService.executeMigration(changelogPath.toString());
    }

    private Map<String, Object> prepareModel(BResourceDefinition definition, String basePackage) {
        Map<String, Object> model = new HashMap<>();
        model.put("basePackage", basePackage);
        model.put("className", definition.resourceName());
        model.put("name", definition.resourceName());
        model.put("tableName", definition.tableName());
        model.put("timestamp", LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMddHHmmss")));

        List<FieldModel> fields = definition.fields().stream()
                .map(this::mapField)
                .collect(Collectors.toList());
        model.put("fields", fields);

        // [Feature] Safe-Retire: Detect columns in DB not in Metadata
        List<String> retiredFields = detectRetiredFields(definition);
        model.put("retiredFields", retiredFields);

        return model;
    }

    private List<String> detectRetiredFields(BResourceDefinition definition) {
        try {
            // Use Baobab.db() singleton to inspect physical schema
            String sql = "SELECT column_name FROM information_schema.columns WHERE table_name = ? AND table_schema = 'public'";
            List<Map<String, Object>> columns = com.baobab.core.Baobab.db().sql(null, sql,
                    List.of(definition.tableName()), com.baobab.core.persistence.RawSqlMode.PRIVILEGED);

            List<String> currentFieldNames = definition.fields().stream()
                    .map(com.baobab.core.metadata.BFieldDefinition::fieldname)
                    .collect(Collectors.toList());

            // System columns to ignore
            List<String> systemColumns = List.of("id", "name", "tenant_id", "owner", "created_at", "modified_at",
                    "created_by", "modified_by", "docstatus", "version", "additional_data");

            return columns.stream()
                    .map(row -> (String) row.get("column_name"))
                    .filter(col -> !currentFieldNames.contains(col))
                    .filter(col -> !systemColumns.contains(col))
                    .filter(col -> !col.startsWith("retired_")) // Don't retire already retired columns
                    .collect(Collectors.toList());
        } catch (Exception e) {
            log.warn("Failed to detect retired fields for {}: {}", definition.resourceName(), e.getMessage());
            return List.of();
        }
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
                .dbColumnName(field.fieldname()) // For now keep same
                .javaType(javaType)
                .sqlType(sqlType)
                .build();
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
        private String dbColumnName;
        private String javaType;
        private String sqlType;
    }
}
