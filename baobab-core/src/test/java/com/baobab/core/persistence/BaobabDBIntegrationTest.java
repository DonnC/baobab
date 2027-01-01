package com.baobab.core.persistence;

import com.baobab.core.document.BaobabDocument;
import com.baobab.core.document.GenericDocument;
import com.baobab.core.exception.BaobabConfigurationException;
import com.baobab.core.exception.BaobabConflictException;
import com.baobab.core.exception.BaobabValidationException;
import com.baobab.core.metadata.*;
import com.baobab.core.security.TenantContext;
import com.baobab.core.security.TenantExecution;
import tools.jackson.databind.ObjectMapper;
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
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class BaobabDBIntegrationTest {

    private static final String JDBC_URL = "jdbc:h2:mem:baobab_core_test;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1";

    private final ObjectMapper objectMapper = JsonMapper.builderWithJackson2Defaults().build();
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
        baobabDB = new BaobabDB(jdbcTemplate, objectMapper, new BaobabListQueryPlanner(BaobabSqlDialect.H2));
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
                    created_by VARCHAR(140),
                    modified_by VARCHAR(140),
                    docstatus INTEGER NOT NULL,
                    version BIGINT NOT NULL,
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
    void typedReadsUseInjectedMetadataWithoutAGlobalSpringContext() {
        seedSalesInvoice("tenant-alpha", "SINV-TYPED-001", "Acme Corp", "Draft");
        TenantContext.setCurrent(new TenantExecution("tenant-alpha", "alice", Set.of(), false));
        var isolatedDatabase = new BaobabDB(jdbcTemplate, objectMapper, new BaobabListQueryPlanner(BaobabSqlDialect.H2), resourceRegistry);
        assertThat(isolatedDatabase.getList(SalesInvoice.class, List.of(), 20, 0)).hasSize(1);
        assertThat(isolatedDatabase.get(SalesInvoice.class, "SINV-TYPED-001").getName()).isEqualTo("SINV-TYPED-001");
    }

    public static class SalesInvoice extends BaobabDocument {
        public SalesInvoice() {}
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
    void inFiltersMatchAnyListedValueAndAnEmptyListMatchesNothing() {
        seedSalesInvoice("tenant-alpha", "SINV-2026-00001", "Acme Corp", "Draft");
        seedSalesInvoice("tenant-alpha", "SINV-2026-00002", "Globex", "Submitted");
        seedSalesInvoice("tenant-alpha", "SINV-2026-00003", "Initech", "Cancelled");
        TenantContext.setCurrent(new TenantExecution("tenant-alpha", "alice", Set.of(), false));

        assertThat(baobabDB.getRawList(salesInvoiceDefinition,
                List.of(new FilterCriterion("status", SqlFilterOperator.IN, List.of("Draft", "Submitted"))),
                20, 0, RawSqlMode.TENANT_SCOPED))
                .extracting(row -> row.get("customer")).containsExactlyInAnyOrder("Acme Corp", "Globex");
        assertThat(baobabDB.getRawList(salesInvoiceDefinition,
                List.of(new FilterCriterion("status", SqlFilterOperator.IN, List.of())), 20, 0, RawSqlMode.TENANT_SCOPED))
                .isEmpty();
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
    void shouldAllowPrivilegedRawListForTenantScopedResourcesWithoutActiveTenantContext() {
        seedSalesInvoice("tenant-alpha", "SINV-2026-00001", "Acme Corp", "Draft");
        seedSalesInvoice("tenant-beta", "SINV-2026-00002", "Globex", "Draft");

        List<Map<String, Object>> rows = baobabDB.getRawList(
                salesInvoiceDefinition,
                List.of(new FilterCriterion("status", SqlFilterOperator.EQ, "Draft")),
                20,
                0,
                RawSqlMode.PRIVILEGED);

        assertThat(rows).hasSize(2);
        assertThat(rows)
                .extracting(row -> row.get("tenant_id"))
                .containsExactlyInAnyOrder("tenant-alpha", "tenant-beta");
    }

    @Test
    void shouldUpdateOnlyWhileExpectedValuesStillMatch() {
        seedSalesInvoice("tenant-alpha", "SINV-2026-00001", "Acme Corp", "Draft");
        TenantContext.setCurrent(new TenantExecution("tenant-alpha", "alice", Set.of(), false));

        boolean first = baobabDB.updateIf(salesInvoiceDefinition, "SINV-2026-00001",
                Map.of("status", "Draft"), Map.of("status", "Submitted"));
        boolean second = baobabDB.updateIf(salesInvoiceDefinition, "SINV-2026-00001",
                Map.of("status", "Draft"), Map.of("status", "Cancelled"));

        assertThat(first).isTrue();
        assertThat(second).isFalse();
        assertThat(baobabDB.getRawRow(salesInvoiceDefinition, "SINV-2026-00001", RawSqlMode.TENANT_SCOPED).orElseThrow())
                .containsEntry("status", "Submitted");
        assertThatThrownBy(() -> baobabDB.updateIf(salesInvoiceDefinition, "SINV-2026-00001",
                Map.of(), Map.of("remarks", "jsonb field")))
                .isInstanceOf(BaobabConfigurationException.class);
    }

    @Test
    void shouldNotUpdateAnotherTenantsRowConditionally() {
        seedSalesInvoice("tenant-beta", "SINV-2026-00002", "Globex", "Draft");
        TenantContext.setCurrent(new TenantExecution("tenant-alpha", "alice", Set.of(), false));

        assertThat(baobabDB.updateIf(salesInvoiceDefinition, "SINV-2026-00002",
                Map.of("status", "Draft"), Map.of("status", "Submitted"))).isFalse();
    }

    @Test
    void rawSqlWithoutADefinitionIsScopedToTheTenantUnlessPrivileged() {
        seedSalesInvoice("tenant-alpha", "SINV-2026-00001", "Acme Corp", "Draft");
        seedSalesInvoice("tenant-beta", "SINV-2026-00002", "Globex", "Draft");

        List<Map<String, Object>> rows = baobabDB.sql(
                null, "SELECT name FROM tabSalesInvoice ORDER BY name", List.of(), RawSqlMode.PRIVILEGED);

        assertThat(rows).hasSize(2);
        assertThatThrownBy(() -> baobabDB.sql(
                null, "SELECT name, tenant_id FROM tabSalesInvoice", List.of(), RawSqlMode.TENANT_SCOPED))
                .as("no tenant is active").isInstanceOf(RuntimeException.class);

        TenantContext.setCurrent(new TenantExecution("tenant-alpha", "alice", Set.of(), false));
        assertThat(baobabDB.sql(null, "SELECT name, tenant_id FROM tabSalesInvoice", List.of(), RawSqlMode.TENANT_SCOPED))
                .extracting(row -> row.get("name")).containsExactly("SINV-2026-00001");
    }

    @Test
    void rawSqlCannotChangeDataEvenWhenTheStatementStartsWithSelect() {
        seedSalesInvoice("tenant-alpha", "SINV-2026-00001", "Acme Corp", "Draft");
        List<String> writes = List.of(
                "SELECT name FROM OLD TABLE (DELETE FROM tabSalesInvoice)",
                "SELECT name FROM FINAL TABLE (UPDATE tabSalesInvoice SET status = 'Paid')",
                "SELECT 1; DELETE FROM tabSalesInvoice",
                "WITH gone AS (DELETE FROM tabSalesInvoice RETURNING name) SELECT name FROM gone");

        for (String write : writes) {
            try {
                baobabDB.sql(null, write, List.of(), RawSqlMode.PRIVILEGED);
            } catch (RuntimeException refused) {
                // Refusing is fine; changing data is not.
            }
            assertThat(jdbcTemplate.queryForList("SELECT status FROM tabSalesInvoice", String.class))
                    .as(write).containsExactly("Draft");
        }
    }

    @Test
    void shouldFailClosedWhenTenantScopedRawSqlCannotBeSafelyScoped() {
        TenantContext.setCurrent(new TenantExecution("tenant-alpha", "alice", Set.of("Administrator"), false));

        assertThatThrownBy(() -> baobabDB.sql(
                salesInvoiceDefinition,
                "SELECT name FROM tabSalesInvoice",
                List.of(),
                RawSqlMode.TENANT_SCOPED)).isInstanceOf(BaobabValidationException.class)
                .hasMessageContaining("tenant_id");
    }

    @Test
    void shouldFlushPendingRelatedDocumentsInSameSaveFlow() {
        BResourceDefinition commentDefinition = new BResourceDefinition(
                "Comment",
                "Comment",
                "core",
                "tabComment",
                true,
                "UUID",
                List.of(
                        new BFieldDefinition("comment-type", "comment_type", "Comment Type", BFieldType.SELECT,
                                FieldStorage.PHYSICAL, true, null, true, true),
                        new BFieldDefinition("comment-ref-document-type", "reference_type", "Reference Document Type",
                                BFieldType.DATA, FieldStorage.PHYSICAL, true, null, true, true),
                        new BFieldDefinition("comment-ref-id", "reference_id", "Reference Id",
                                BFieldType.DATA, FieldStorage.PHYSICAL, true, null, true, true),
                        new BFieldDefinition("comment-author", "comment_by", "Comment By", BFieldType.DATA,
                                FieldStorage.PHYSICAL, true, null, true, true),
                        new BFieldDefinition("comment-content", "content", "Content", BFieldType.TEXT,
                                FieldStorage.JSONB, true, null, false, false)));
        BResourceDefinition fileDefinition = new BResourceDefinition(
                "File",
                "File",
                "core",
                "tabFile",
                true,
                "UUID",
                List.of(
                        new BFieldDefinition("file-name", "file_name", "File Name", BFieldType.DATA,
                                FieldStorage.PHYSICAL, true, null, true, true),
                        new BFieldDefinition("file-url", "file_url", "File Url", BFieldType.DATA,
                                FieldStorage.PHYSICAL, true, null, false, false),
                        new BFieldDefinition("file-private", "is_private", "Is Private", BFieldType.BOOLEAN,
                                FieldStorage.PHYSICAL, true, null, false, false),
                        new BFieldDefinition("file-attached-to-document-type", "attached_to_type", "Attached To Document Type",
                                BFieldType.DATA, FieldStorage.PHYSICAL, true, null, true, true),
                        new BFieldDefinition("file-attached-to-id", "attached_to_id", "Attached To Id",
                                BFieldType.DATA, FieldStorage.PHYSICAL, true, null, true, true)));
        BResourceDefinition workflowDefinition = new BResourceDefinition(
                "WorkflowAction",
                "Workflow Action",
                "core",
                "tabWorkflowAction",
                true,
                "UUID",
                List.of(
                        new BFieldDefinition("workflow-ref-document-type", "reference_type", "Reference Document Type",
                                BFieldType.DATA, FieldStorage.PHYSICAL, true, null, true, true),
                        new BFieldDefinition("workflow-ref-id", "reference_id", "Reference Id",
                                BFieldType.DATA, FieldStorage.PHYSICAL, true, null, true, true),
                        new BFieldDefinition("workflow-current-state", "current_state", "Current State",
                                BFieldType.DATA, FieldStorage.PHYSICAL, true, null, false, false),
                        new BFieldDefinition("workflow-next-state", "next_state", "Next State", BFieldType.DATA,
                                FieldStorage.PHYSICAL, true, null, false, false),
                        new BFieldDefinition("workflow-action", "action", "Action", BFieldType.DATA,
                                FieldStorage.PHYSICAL, true, null, false, false),
                        new BFieldDefinition("workflow-completed-by", "completed_by", "Completed By", BFieldType.DATA,
                                FieldStorage.PHYSICAL, true, null, false, false)));

        resourceRegistry.register(commentDefinition);
        resourceRegistry.register(fileDefinition);
        resourceRegistry.register(workflowDefinition);
        baobabDB = new BaobabDB(jdbcTemplate, objectMapper, new BaobabListQueryPlanner(BaobabSqlDialect.H2), resourceRegistry);

        jdbcTemplate.execute("DROP TABLE IF EXISTS tabComment");
        jdbcTemplate.execute("""
                CREATE TABLE tabComment (
                    id UUID PRIMARY KEY,
                    name VARCHAR(140) NOT NULL,
                    tenant_id VARCHAR(140) NOT NULL,
                    owner VARCHAR(140),
                    created_at TIMESTAMP WITH TIME ZONE NOT NULL,
                    modified_at TIMESTAMP WITH TIME ZONE NOT NULL,
                    created_by VARCHAR(140),
                    modified_by VARCHAR(140),
                    docstatus INTEGER NOT NULL,
                    version BIGINT NOT NULL,
                    comment_type VARCHAR(64) NOT NULL,
                    reference_type VARCHAR(140) NOT NULL,
                    reference_id UUID NOT NULL,
                    comment_by VARCHAR(140) NOT NULL,
                    additional_data CLOB NOT NULL DEFAULT '{}'
                )
                """);
        jdbcTemplate.execute("DROP TABLE IF EXISTS tabFile");
        jdbcTemplate.execute("""
                CREATE TABLE tabFile (
                    id UUID PRIMARY KEY,
                    name VARCHAR(140) NOT NULL,
                    tenant_id VARCHAR(140) NOT NULL,
                    owner VARCHAR(140),
                    created_at TIMESTAMP WITH TIME ZONE NOT NULL,
                    modified_at TIMESTAMP WITH TIME ZONE NOT NULL,
                    created_by VARCHAR(140),
                    modified_by VARCHAR(140),
                    docstatus INTEGER NOT NULL,
                    version BIGINT NOT NULL,
                    file_name VARCHAR(255) NOT NULL,
                    file_url VARCHAR(255) NOT NULL,
                    is_private BOOLEAN NOT NULL,
                    attached_to_type VARCHAR(140) NOT NULL,
                    attached_to_id UUID NOT NULL,
                    additional_data CLOB NOT NULL DEFAULT '{}'
                )
                """);
        jdbcTemplate.execute("DROP TABLE IF EXISTS tabWorkflowAction");
        jdbcTemplate.execute("""
                CREATE TABLE tabWorkflowAction (
                    id UUID PRIMARY KEY,
                    name VARCHAR(140) NOT NULL,
                    tenant_id VARCHAR(140) NOT NULL,
                    owner VARCHAR(140),
                    created_at TIMESTAMP WITH TIME ZONE NOT NULL,
                    modified_at TIMESTAMP WITH TIME ZONE NOT NULL,
                    created_by VARCHAR(140),
                    modified_by VARCHAR(140),
                    docstatus INTEGER NOT NULL,
                    version BIGINT NOT NULL,
                    reference_type VARCHAR(140) NOT NULL,
                    reference_id UUID NOT NULL,
                    current_state VARCHAR(140) NOT NULL,
                    next_state VARCHAR(140) NOT NULL,
                    action VARCHAR(140) NOT NULL,
                    completed_by VARCHAR(140) NOT NULL,
                    additional_data CLOB NOT NULL DEFAULT '{}'
                )
                """);

        TenantContext.setCurrent(new TenantExecution("tenant-alpha", "alice", Set.of("Administrator"), false));
        GenericDocument invoice = new GenericDocument();
        invoice.setId(UUID.fromString("22222222-2222-2222-2222-222222222222"));
        invoice.setName("SINV-2026-00009");
        invoice.setTenantId("tenant-alpha");
        invoice.setOwner("alice");
        invoice.setCreatedAt(Instant.parse("2026-05-27T10:15:30Z"));
        invoice.setModifiedAt(Instant.parse("2026-05-27T10:15:30Z"));
        invoice.setDocstatus(0);
        invoice.setData(Map.of(
                "customer", "Acme Corp",
                "status", "Draft",
                "currency", "USD",
                "total_amount", 1500.00));
        invoice.addComment("Comment", "Reviewed by finance", "alice")
                .attachFile("invoice.pdf", "s3://files/invoice.pdf", true)
                .recordWorkflowAction("Approve", "Draft", "Approved", "alice");

        baobabDB.save(salesInvoiceDefinition, invoice);

        assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM tabComment", Integer.class)).isEqualTo(1);
        assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM tabFile", Integer.class)).isEqualTo(1);
        assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM tabWorkflowAction", Integer.class)).isEqualTo(1);
        assertThat(jdbcTemplate.queryForObject("SELECT reference_id FROM tabComment", UUID.class))
                .isEqualTo(invoice.getId());
        assertThat(jdbcTemplate.queryForObject("SELECT attached_to_id FROM tabFile", UUID.class))
                .isEqualTo(invoice.getId());
        assertThat(jdbcTemplate.queryForObject("SELECT reference_type FROM tabWorkflowAction", String.class))
                .isEqualTo("SalesInvoice");
    }

    @Test
    void shouldRefuseToSaveACopyThatSomeoneElseChangedSince() {
        seedSalesInvoice("tenant-alpha", "SINV-2026-00001", "Acme Corp", "Draft");
        TenantContext.setCurrent(new TenantExecution("tenant-alpha", "alice", Set.of(), false));
        BaobabDocument first = loadInvoice("SINV-2026-00001");
        BaobabDocument second = loadInvoice("SINV-2026-00001");

        first.getData().put("status", "Submitted");
        baobabDB.save(salesInvoiceDefinition, first);
        second.getData().put("customer", "Globex");

        assertThatThrownBy(() -> baobabDB.save(salesInvoiceDefinition, second))
                .isInstanceOf(BaobabConflictException.class)
                .hasMessageContaining("changed since it was loaded");
        assertThat(loadInvoice("SINV-2026-00001").getData())
                .containsEntry("status", "Submitted")
                .containsEntry("customer", "Acme Corp");
        assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM tabSalesInvoice", Integer.class)).isEqualTo(1);
    }

    @Test
    void shouldSaveTheSameCopyMoreThanOnce() {
        seedSalesInvoice("tenant-alpha", "SINV-2026-00001", "Acme Corp", "Draft");
        TenantContext.setCurrent(new TenantExecution("tenant-alpha", "alice", Set.of(), false));
        BaobabDocument invoice = loadInvoice("SINV-2026-00001");

        invoice.getData().put("status", "Submitted");
        baobabDB.save(salesInvoiceDefinition, invoice);
        invoice.getData().put("status", "Paid");
        baobabDB.save(salesInvoiceDefinition, invoice);

        BaobabDocument stored = loadInvoice("SINV-2026-00001");
        assertThat(stored.getData()).containsEntry("status", "Paid");
        assertThat(stored.getVersion()).isEqualTo(2L).isEqualTo(invoice.getVersion());
    }

    @Test
    void shouldSaveWithoutAVersionCheckWhenTheCopyHasNone() {
        seedSalesInvoice("tenant-alpha", "SINV-2026-00001", "Acme Corp", "Draft");
        TenantContext.setCurrent(new TenantExecution("tenant-alpha", "alice", Set.of(), false));
        BaobabDocument invoice = loadInvoice("SINV-2026-00001");
        baobabDB.save(salesInvoiceDefinition, loadInvoice("SINV-2026-00001"));

        invoice.setVersion(null);
        invoice.getData().put("status", "Submitted");
        baobabDB.save(salesInvoiceDefinition, invoice);

        assertThat(loadInvoice("SINV-2026-00001").getData()).containsEntry("status", "Submitted");
    }

    private BaobabDocument loadInvoice(String name) {
        return baobabDB.getDocument(salesInvoiceDefinition, name).orElseThrow();
    }

    private void seedSalesInvoice(String tenantId, String name, String customer, String status) {
        jdbcTemplate.update("""
                INSERT INTO tabSalesInvoice (
                    id, name, tenant_id, owner, created_at, modified_at, created_by, modified_by, docstatus, version,
                    customer, status, currency, total_amount, additional_data
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """,
                UUID.randomUUID(),
                name,
                tenantId,
                "seed",
                Instant.parse("2026-05-27T10:15:30Z"),
                Instant.parse("2026-05-27T10:15:30Z"),
                "seed",
                "seed",
                0,
                0L,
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
                "SINV-{YYYY}-{#####}",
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
