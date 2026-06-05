package com.baobab.core.persistence;

import com.baobab.core.metadata.BFieldDefinition;
import com.baobab.core.metadata.BFieldType;
import com.baobab.core.metadata.BResourceDefinition;
import com.baobab.core.metadata.FieldStorage;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class BaobabListQueryPlannerTest {

    private final BaobabListQueryPlanner planner = new BaobabListQueryPlanner();

    @Test
    void shouldBuildTenantScopedQueryForPhysicalAndJsonbFilters() {
        BResourceDefinition definition = new BResourceDefinition(
                "Task",
                "Task",
                "task",
                "tabTask",
                true,
                "TSK-.YYYY.-.#####",
                List.of(
                        new BFieldDefinition("task-subject", "subject", "Subject", BFieldType.DATA, FieldStorage.PHYSICAL, true, null, true, true),
                        new BFieldDefinition("task-status", "status", "Status", BFieldType.SELECT, FieldStorage.PHYSICAL, true, "Open", true, true),
                        new BFieldDefinition("task-description", "description", "Description", BFieldType.TEXT, FieldStorage.JSONB, false, null, false, false)
                )
        );

        ListQueryPlan plan = planner.planListQuery(
                definition,
                List.of(
                        new FilterCriterion("status", SqlFilterOperator.EQ, "Open"),
                        new FilterCriterion("description", SqlFilterOperator.LIKE, "%follow up%")
                ),
                20,
                0,
                "tenant-a"
        );

        assertThat(plan.sql())
                .contains("SELECT * FROM tabTask")
                .contains("tenant_id = ?")
                .contains("status = ?")
                .contains("additional_data ->> 'description' LIKE ?");
        assertThat(plan.parameters()).containsExactly("tenant-a", "Open", "%follow up%", 20, 0);
    }

    @Test
    void shouldPrepareInsertStatementBySplittingPhysicalAndJsonbFields() {
        BResourceDefinition definition = new BResourceDefinition(
                "Task",
                "Task",
                "task",
                "tabTask",
                true,
                "TSK-.YYYY.-.#####",
                List.of(
                        new BFieldDefinition("task-subject", "subject", "Subject", BFieldType.DATA, FieldStorage.PHYSICAL, true, null, true, true),
                        new BFieldDefinition("task-status", "status", "Status", BFieldType.SELECT, FieldStorage.PHYSICAL, true, "Open", true, true),
                        new BFieldDefinition("task-priority", "priority", "Priority", BFieldType.SELECT, FieldStorage.PHYSICAL, true, "Medium", true, true),
                        new BFieldDefinition("task-description", "description", "Description", BFieldType.TEXT, FieldStorage.JSONB, false, null, false, false),
                        new BFieldDefinition("task-assigned-to", "assigned_to", "Assigned To", BFieldType.LINK, FieldStorage.JSONB, false, null, false, false)
                )
        );

        com.baobab.core.domain.BaseBResource resource = new com.baobab.core.domain.BaseBResource();
        resource.setId(java.util.UUID.fromString("b51977ca-fc34-4ef6-8b17-9f94d2fc32a7"));
        resource.setName("TSK-2026-00001");
        resource.setTenantId("tenant-a");
        resource.setOwner("demo@example.com");
        resource.setCreatedAt(java.time.Instant.parse("2026-05-27T10:15:30Z"));
        resource.setModifiedAt(java.time.Instant.parse("2026-05-27T10:15:30Z"));
        resource.setDocstatus(0);
        resource.setDynamicValue("subject", "Task subject");
        resource.setDynamicValue("status", "Open");
        resource.setDynamicValue("priority", "Medium");
        resource.setDynamicValue("description", "Review customer onboarding flow");
        resource.setDynamicValue("assigned_to", "operator@example.com");

        BaobabDB baobabDB = new BaobabDB(new com.fasterxml.jackson.databind.ObjectMapper(), planner);
        PreparedInsertStatement statement = baobabDB.prepareInsert(definition, resource);

        assertThat(statement.sql())
                .contains("INSERT INTO tabTask")
                .contains("subject")
                .contains("status")
                .contains("priority")
                .contains("additional_data");
        assertThat(statement.parameters())
                .contains("Task subject", "Open", "Medium")
                .last()
                .asString()
                .contains("description")
                .contains("assigned_to")
                .doesNotContain("subject");
    }
}
