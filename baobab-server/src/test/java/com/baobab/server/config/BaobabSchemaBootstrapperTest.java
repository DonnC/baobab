package com.baobab.server.config;

import com.baobab.core.metadata.BFieldDefinition;
import com.baobab.core.metadata.BFieldType;
import com.baobab.core.metadata.BResourceDefinition;
import com.baobab.core.metadata.BResourceRegistry;
import com.baobab.core.metadata.FieldStorage;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(properties = {
        "baobab.bootstrap.workspace=target/test-runtime-schema"
})
@ActiveProfiles("test")
class BaobabSchemaBootstrapperTest {

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private BResourceRegistry resourceRegistry;

    @Autowired
    private BaobabSchemaBootstrapper schemaBootstrapper;

    @Test
    void shouldCreateTaskAppTablesDuringServerBootstrap() {
        assertThat(tableExists("tabTask")).isTrue();
        assertThat(tableExists("tabProject")).isTrue();
        assertThat(tableExists("tabSubTaskItem")).isTrue();
        assertThat(columnExists("tabSubTaskItem", "parent_id")).isTrue();
        assertThat(columnExists("tabTask", "description")).isFalse();
        assertThat(columnExists("tabTask", "assigned_to")).isFalse();
        assertThat(columnExists("tabTask", "completion_artifact_url")).isFalse();
        assertThat(columnExists("tabTask", "sub_task_items")).isFalse();
    }

    @Test
    void shouldApplyDocumentDefinitionChangesWhenSchemaIsResynchronized() {
        BResourceDefinition currentTask = resourceRegistry.getRequired("Task");
        BResourceDefinition updatedTask = new BResourceDefinition(
                currentTask.resourceName(),
                currentTask.resourceLabel(),
                currentTask.module(),
                currentTask.tableName(),
                currentTask.tenantScoped(),
                currentTask.autoname(),
                currentTask.trackChanges(),
                List.of(
                        new BFieldDefinition("task-subject", "subject", "Subject", BFieldType.DATA, FieldStorage.PHYSICAL, true,
                                null, true, true),
                        new BFieldDefinition("task-description", "description", "Description", BFieldType.TEXT, FieldStorage.JSONB, false,
                                null, false, false),
                        new BFieldDefinition("task-status", "status", "Status", BFieldType.SELECT, FieldStorage.PHYSICAL, true,
                                "Open", true, true),
                        new BFieldDefinition("task-due-date", "due_date", "Due Date", BFieldType.DATE, FieldStorage.PHYSICAL, false,
                                null, true, true),
                        new BFieldDefinition("task-assigned-to", "assigned_to", "Assigned To", BFieldType.LINK, FieldStorage.JSONB, false,
                                null, false, false, "User"),
                        new BFieldDefinition("task-project", "project", "Project", BFieldType.LINK, FieldStorage.PHYSICAL, false,
                                null, true, true, "Project"),
                        new BFieldDefinition("task-completion-artifact-url", "completion_artifact_url", "Completion Artifact URL",
                                BFieldType.DATA, FieldStorage.JSONB, false, null, false, false),
                        new BFieldDefinition("task-sub-task-items", "sub_task_items", "Sub Task Items", BFieldType.TABLE,
                                FieldStorage.JSONB, false, null, false, false, "SubTaskItem"),
                        new BFieldDefinition("task-resolution-code", "resolution_code", "Resolution Code", BFieldType.DATA,
                                FieldStorage.PHYSICAL, false, null, true, false)));

        resourceRegistry.register(updatedTask);
        schemaBootstrapper.syncAllSchemas();

        assertThat(columnExists("tabTask", "resolution_code")).isTrue();
        assertThat(columnExists("tabTask", "priority")).isFalse();
        assertThat(renamedPriorityColumnExists()).isTrue();
    }

    private boolean tableExists(String tableName) {
        Integer count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM INFORMATION_SCHEMA.TABLES WHERE LOWER(TABLE_NAME) = LOWER(?)",
                Integer.class,
                tableName);
        return count != null && count > 0;
    }

    private boolean columnExists(String tableName, String columnName) {
        Integer count = jdbcTemplate.queryForObject(
                """
                        SELECT COUNT(*)
                        FROM INFORMATION_SCHEMA.COLUMNS
                        WHERE LOWER(TABLE_NAME) = LOWER(?)
                          AND LOWER(COLUMN_NAME) = LOWER(?)
                        """,
                Integer.class,
                tableName,
                columnName);
        return count != null && count > 0;
    }

    private boolean renamedPriorityColumnExists() {
        Integer count = jdbcTemplate.queryForObject(
                """
                        SELECT COUNT(*)
                        FROM INFORMATION_SCHEMA.COLUMNS
                        WHERE LOWER(TABLE_NAME) = 'tabtask'
                          AND LOWER(COLUMN_NAME) LIKE '__del\\_%\\_priority' ESCAPE '\\'
                        """,
                Integer.class);
        return count != null && count > 0;
    }
}
