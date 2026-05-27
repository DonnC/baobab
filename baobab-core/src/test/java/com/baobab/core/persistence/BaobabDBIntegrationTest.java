package com.baobab.core.persistence;

import com.baobab.core.domain.BaseBResource;
import com.baobab.core.metadata.BResourceDefinition;
import com.baobab.core.metadata.BResourceRegistry;
import com.baobab.core.metadata.InMemoryBResourceRegistry;
import com.baobab.core.security.TenantContext;
import com.baobab.core.security.TenantExecution;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class BaobabDBIntegrationTest {

    private static final String JDBC_URL = "jdbc:h2:mem:baobab_core_test;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1";

    private final ObjectMapper objectMapper = new ObjectMapper().findAndRegisterModules();
    private final BResourceRegistry resourceRegistry = new InMemoryBResourceRegistry();

    private JdbcTemplate jdbcTemplate;
    private BaobabDB baobabDB;
    private BResourceDefinition taskDefinition;

    @BeforeEach
    void setUp() {
        DriverManagerDataSource dataSource = new DriverManagerDataSource();
        dataSource.setDriverClassName("org.h2.Driver");
        dataSource.setUrl(JDBC_URL);
        dataSource.setUsername("sa");
        dataSource.setPassword("");

        jdbcTemplate = new JdbcTemplate(dataSource);
        baobabDB = new BaobabDB(jdbcTemplate, objectMapper, new BaobabListQueryPlanner());
        taskDefinition = TestTaskDefinitionFactory.taskDefinition();
        resourceRegistry.register(taskDefinition);

        jdbcTemplate.execute("DROP TABLE IF EXISTS tabTask");
        jdbcTemplate.execute("""
                CREATE TABLE tabTask (
                    id UUID PRIMARY KEY,
                    name VARCHAR(140) NOT NULL,
                    tenant_id VARCHAR(140) NOT NULL,
                    owner VARCHAR(140),
                    created_at TIMESTAMP WITH TIME ZONE NOT NULL,
                    modified_at TIMESTAMP WITH TIME ZONE NOT NULL,
                    docstatus INTEGER NOT NULL,
                    subject VARCHAR(255) NOT NULL,
                    status VARCHAR(64) NOT NULL,
                    priority VARCHAR(64) NOT NULL,
                    due_date DATE NULL,
                    additional_data CLOB NOT NULL DEFAULT '{}'
                )
                """);
        jdbcTemplate.execute("CREATE UNIQUE INDEX idx_task_tenant_name ON tabTask (tenant_id, name)");
    }

    @AfterEach
    void tearDown() {
        TenantContext.clear();
    }

    @Test
    void shouldPersistAndHydrateHybridTaskDocument() {
        TenantContext.setCurrent(new TenantExecution("tenant-alpha", "alice", Set.of("Administrator"), false));
        BaseBResource resource = new BaseBResource();
        resource.setId(UUID.fromString("11111111-1111-1111-1111-111111111111"));
        resource.setName("TSK-2026-00001");
        resource.setTenantId("tenant-alpha");
        resource.setOwner("alice");
        resource.setCreatedAt(Instant.parse("2026-05-27T10:15:30Z"));
        resource.setModifiedAt(Instant.parse("2026-05-27T10:15:30Z"));
        resource.setDocstatus(0);
        resource.setAdditionalData(Map.of(
                "subject", "Prepare board pack",
                "status", "Open",
                "priority", "High",
                "description", "Include lending metrics",
                "assigned_to", "manager@example.com"
        ));

        BaseBResource saved = baobabDB.save(taskDefinition, resource);
        Optional<BaseBResource> loaded = baobabDB.getDoc(taskDefinition, "TSK-2026-00001");

        assertThat(saved.getName()).isEqualTo("TSK-2026-00001");
        assertThat(loaded).isPresent();
        assertThat(loaded.orElseThrow().getAdditionalData())
                .containsEntry("subject", "Prepare board pack")
                .containsEntry("status", "Open")
                .containsEntry("priority", "High")
                .containsEntry("description", "Include lending metrics")
                .containsEntry("assigned_to", "manager@example.com");
    }

    @Test
    void shouldApplyTenantScopingAcrossDocumentHelpers() {
        seedTask("tenant-alpha", "TSK-2026-00001", "Alpha task", "Open");
        seedTask("tenant-beta", "TSK-2026-00002", "Beta task", "Open");

        TenantContext.setCurrent(new TenantExecution("tenant-alpha", "alice", Set.of("Administrator"), false));

        assertThat(baobabDB.getDoc(taskDefinition, "TSK-2026-00001")).isPresent();
        assertThat(baobabDB.getDoc(taskDefinition, "TSK-2026-00002")).isEmpty();
        assertThat(baobabDB.exists(taskDefinition, "TSK-2026-00001")).isTrue();
        assertThat(baobabDB.exists(taskDefinition, "TSK-2026-00002")).isFalse();
        assertThat(baobabDB.count(taskDefinition, List.of())).isEqualTo(1);
        assertThat(baobabDB.getList(taskDefinition, List.of(), 20, 0)).hasSize(1);
    }

    @Test
    void shouldOfferTenantScopedRawSqlForAdvancedQueries() {
        seedTask("tenant-alpha", "TSK-2026-00001", "Alpha task", "Open");
        seedTask("tenant-beta", "TSK-2026-00002", "Beta task", "Open");
        TenantContext.setCurrent(new TenantExecution("tenant-alpha", "alice", Set.of("Administrator"), false));

        List<Map<String, Object>> rows = baobabDB.sql(
                taskDefinition,
                "SELECT name, tenant_id, subject FROM tabTask ORDER BY name",
                List.of(),
                RawSqlMode.TENANT_SCOPED
        );

        assertThat(rows).hasSize(1);
        assertThat(rows.get(0)).containsEntry("name", "TSK-2026-00001");
    }

    @Test
    void shouldFailClosedWhenTenantScopedRawSqlCannotBeSafelyScoped() {
        TenantContext.setCurrent(new TenantExecution("tenant-alpha", "alice", Set.of("Administrator"), false));

        assertThatThrownBy(() -> baobabDB.sql(
                taskDefinition,
                "SELECT name FROM tabTask",
                List.of(),
                RawSqlMode.TENANT_SCOPED
        )).isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("tenant_id");
    }

    private void seedTask(String tenantId, String name, String subject, String status) {
        jdbcTemplate.update("""
                INSERT INTO tabTask (
                    id, name, tenant_id, owner, created_at, modified_at, docstatus,
                    subject, status, priority, due_date, additional_data
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """,
                UUID.randomUUID(),
                name,
                tenantId,
                "seed",
                Instant.parse("2026-05-27T10:15:30Z"),
                Instant.parse("2026-05-27T10:15:30Z"),
                0,
                subject,
                status,
                "Medium",
                null,
                "{\"description\":\"seeded\"}"
        );
    }
}
