package com.baobab.core.persistence;

import com.baobab.core.document.BaobabDocument;
import com.baobab.core.document.GenericDocument;
import com.baobab.core.metadata.*;
import com.baobab.core.security.TenantContext;
import com.baobab.core.security.TenantExecution;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import java.math.BigDecimal;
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
    private BResourceDefinition salesInvoiceDefinition;

    @BeforeEach
    void setUp() {
        DriverManagerDataSource dataSource = new DriverManagerDataSource();
        dataSource.setDriverClassName("org.h2.Driver");
        dataSource.setUrl(JDBC_URL);
        dataSource.setUsername("sa");
        dataSource.setPassword("");

        jdbcTemplate = new JdbcTemplate(dataSource);
        baobabDB = new BaobabDB(jdbcTemplate, objectMapper, new BaobabListQueryPlanner());
        salesInvoiceDefinition = createSalesInvoiceDefinition();
        resourceRegistry.register(salesInvoiceDefinition);

        jdbcTemplate.execute("DROP TABLE IF EXISTS tabSalesInvoice");
        jdbcTemplate.execute("""
                CREATE TABLE tabSalesInvoice (
                    id UUID PRIMARY KEY,
                    name VARCHAR(140) NOT NULL,
                    tenant_id VARCHAR(140) NOT NULL,
                    owner VARCHAR(140),
                    created_at TIMESTAMP WITH TIME ZONE NOT NULL,
                    modified_at TIMESTAMP WITH TIME ZONE NOT NULL,
                    docstatus INTEGER NOT NULL,
                    customer VARCHAR(255) NOT NULL,
                    status VARCHAR(64) NOT NULL,
                    currency VARCHAR(10) NOT NULL,
                    total_amount DECIMAL(18,2) NULL,
                    additional_data CLOB NOT NULL DEFAULT '{}'
                )
                """);
        jdbcTemplate.execute("CREATE UNIQUE INDEX idx_sinv_tenant_name ON tabSalesInvoice (tenant_id, name)");
    }

    @AfterEach
    void tearDown() {
        TenantContext.clear();
    }

    @Test
    void shouldPersistAndHydrateHybridSalesInvoiceDocument() {
        TenantContext.setCurrent(new TenantExecution("tenant-alpha", "alice", Set.of("Administrator"), false));
        GenericDocument resource = new GenericDocument();
        resource.setId(UUID.fromString("11111111-1111-1111-1111-111111111111"));
        resource.setName("SINV-2026-00001");
        resource.setTenantId("tenant-alpha");
        resource.setOwner("alice");
        resource.setCreatedAt(Instant.parse("2026-05-27T10:15:30Z"));
        resource.setModifiedAt(Instant.parse("2026-05-27T10:15:30Z"));
        resource.setDocstatus(0);
        resource.setData(Map.of(
                "customer", "Acme Corp",
                "status", "Draft",
                "currency", "USD",
                "total_amount", 1500.00,
                "remarks", "Urgent delivery"));

        BaobabDocument saved = baobabDB.save(salesInvoiceDefinition, resource);
        Optional<BaobabDocument> loaded = baobabDB.getDocument(salesInvoiceDefinition, "SINV-2026-00001");

        assertThat(saved.getName()).isEqualTo("SINV-2026-00001");
        assertThat(loaded).isPresent();
        assertThat(loaded.orElseThrow().getData())
                .containsEntry("customer", "Acme Corp")
                .containsEntry("status", "Draft")
                .containsEntry("currency", "USD")
                .containsEntry("total_amount", new BigDecimal("1500.00"))
                .containsEntry("remarks", "Urgent delivery");
    }

    @Test
    void shouldApplyTenantScopingAcrossDocumentHelpers() {
        seedSalesInvoice("tenant-alpha", "SINV-2026-00001", "Acme Corp", "Draft");
        seedSalesInvoice("tenant-beta", "SINV-2026-00002", "Globex", "Draft");

        TenantContext.setCurrent(new TenantExecution("tenant-alpha", "alice", Set.of("Administrator"), false));

        assertThat(baobabDB.getDocument(salesInvoiceDefinition, "SINV-2026-00001")).isPresent();
        assertThat(baobabDB.getDocument(salesInvoiceDefinition, "SINV-2026-00002")).isEmpty();
        assertThat(baobabDB.exists(salesInvoiceDefinition, "SINV-2026-00001")).isTrue();
        assertThat(baobabDB.exists(salesInvoiceDefinition, "SINV-2026-00002")).isFalse();
        assertThat(baobabDB.count(salesInvoiceDefinition, List.of())).isEqualTo(1);
        assertThat(baobabDB.getList(salesInvoiceDefinition, List.of(), 20, 0)).hasSize(1);
    }

    @Test
    void shouldOfferTenantScopedRawSqlForAdvancedQueries() {
        seedSalesInvoice("tenant-alpha", "SINV-2026-00001", "Acme Corp", "Draft");
        seedSalesInvoice("tenant-beta", "SINV-2026-00002", "Globex", "Draft");
        TenantContext.setCurrent(new TenantExecution("tenant-alpha", "alice", Set.of("Administrator"), false));

        List<Map<String, Object>> rows = baobabDB.sql(
                salesInvoiceDefinition,
                "SELECT name, tenant_id, customer FROM tabSalesInvoice ORDER BY name",
                List.of(),
                RawSqlMode.TENANT_SCOPED);

        assertThat(rows).hasSize(1);
        assertThat(rows.get(0)).containsEntry("name", "SINV-2026-00001");
    }

    @Test
    void shouldExposeDbShapedRawRowForSuperUsers() {
        seedSalesInvoice("tenant-alpha", "SINV-2026-00001", "Acme Corp", "Draft");
        TenantContext.setCurrent(new TenantExecution("tenant-alpha", "alice", Set.of("Administrator"), false));

        Optional<Map<String, Object>> rawRow = baobabDB.getRawRow(
                salesInvoiceDefinition,
                "SINV-2026-00001",
                RawSqlMode.TENANT_SCOPED);

        assertThat(rawRow).isPresent();
        assertThat(rawRow.orElseThrow())
                .containsEntry("name", "SINV-2026-00001")
                .containsEntry("customer", "Acme Corp")
                .containsEntry("status", "Draft")
                .containsEntry("currency", "USD")
                .containsKey("additional_data")
                .doesNotContainKey("remarks");
        assertThat(rawRow.orElseThrow().get("additional_data"))
                .isEqualTo(Map.of("remarks", "seeded"));
    }

    @Test
    void shouldScopeRawRowByTenantUnlessPrivilegedModeIsUsed() {
        seedSalesInvoice("tenant-alpha", "SINV-2026-00001", "Acme Corp", "Draft");
        seedSalesInvoice("tenant-beta", "SINV-2026-00002", "Globex", "Draft");
        TenantContext.setCurrent(new TenantExecution("tenant-alpha", "alice", Set.of("Administrator"), false));

        Optional<Map<String, Object>> tenantScoped = baobabDB.getRawRow(
                salesInvoiceDefinition,
                "SINV-2026-00002",
                RawSqlMode.TENANT_SCOPED);
        Optional<Map<String, Object>> privileged = baobabDB.getRawRow(
                salesInvoiceDefinition,
                "SINV-2026-00002",
                RawSqlMode.PRIVILEGED);

        assertThat(tenantScoped).isEmpty();
        assertThat(privileged).isPresent();
        assertThat(privileged.orElseThrow()).containsEntry("tenant_id", "tenant-beta");
    }

    @Test
    void shouldExposeRawListWithoutMergingAdditionalDataIntoTopLevel() {
        seedSalesInvoice("tenant-alpha", "SINV-2026-00001", "Acme Corp", "Draft");
        TenantContext.setCurrent(new TenantExecution("tenant-alpha", "alice", Set.of("Administrator"), false));

        List<Map<String, Object>> rows = baobabDB.getRawList(
                salesInvoiceDefinition,
                List.of(new FilterCriterion("status", SqlFilterOperator.EQ, "Draft")),
                20,
                0,
                RawSqlMode.TENANT_SCOPED);

        assertThat(rows).hasSize(1);
        assertThat(rows.get(0))
                .containsEntry("status", "Draft")
                .containsKey("additional_data")
                .doesNotContainKey("remarks");
    }

    @Test
    void shouldFailClosedWhenTenantScopedRawSqlCannotBeSafelyScoped() {
        TenantContext.setCurrent(new TenantExecution("tenant-alpha", "alice", Set.of("Administrator"), false));

        assertThatThrownBy(() -> baobabDB.sql(
                salesInvoiceDefinition,
                "SELECT name FROM tabSalesInvoice",
                List.of(),
                RawSqlMode.TENANT_SCOPED)).isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("tenant_id");
    }

    private void seedSalesInvoice(String tenantId, String name, String customer, String status) {
        jdbcTemplate.update("""
                INSERT INTO tabSalesInvoice (
                    id, name, tenant_id, owner, created_at, modified_at, docstatus,
                    customer, status, currency, total_amount, additional_data
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """,
                UUID.randomUUID(),
                name,
                tenantId,
                "seed",
                Instant.parse("2026-05-27T10:15:30Z"),
                Instant.parse("2026-05-27T10:15:30Z"),
                0,
                customer,
                status,
                "USD",
                0.0,
                "{\"remarks\":\"seeded\"}");
    }

    private static BResourceDefinition createSalesInvoiceDefinition() {
        return new BResourceDefinition(
                "SalesInvoice",
                "Sales Invoice",
                "sales_invoice",
                "tabSalesInvoice",
                true,
                "SINV-.YYYY.-.#####",
                List.of(
                        new BFieldDefinition("sinv-customer", "customer", "Customer", BFieldType.DATA,
                                FieldStorage.PHYSICAL, true, null, true, true),
                        new BFieldDefinition("sinv-status", "status", "Status", BFieldType.SELECT,
                                FieldStorage.PHYSICAL, true, "Draft", true, true),
                        new BFieldDefinition("sinv-currency", "currency", "Currency", BFieldType.DATA,
                                FieldStorage.PHYSICAL, true, "USD", true, true),
                        new BFieldDefinition("sinv-total", "total_amount", "Total Amount", BFieldType.CURRENCY,
                                FieldStorage.PHYSICAL, false, "0.0", false, false)));
    }
}
