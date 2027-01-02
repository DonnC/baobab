package com.baobab.core.persistence;

import com.baobab.core.domain.BaseBResource;
import com.baobab.core.exception.BaobabValidationException;
import com.baobab.core.metadata.BFieldDefinition;
import com.baobab.core.metadata.BFieldType;
import com.baobab.core.metadata.BResourceDefinition;
import com.baobab.core.metadata.BTreeSettings;
import com.baobab.core.metadata.FieldStorage;
import com.baobab.core.metadata.InMemoryBResourceRegistry;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.Test;

import java.util.List;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;

class BaobabListQueryPlannerTest {

    private final BaobabListQueryPlanner planner = new BaobabListQueryPlanner();

    @Test
    void summariesSelectOnlyRequestedColumnsAndBindInstantWithTheDialect() {
        var definition = new BResourceDefinition("ExceptionLog","Exception Log","core","tabExceptionLog",true,"UUID",
                List.of(new BFieldDefinition("seen","last_seen","Last Seen",BFieldType.DATETIME,FieldStorage.PHYSICAL,false,null,true,true),
                        new BFieldDefinition("trace","stack_trace","Stack Trace",BFieldType.TEXT,FieldStorage.JSONB,false,null,false,false)));
        var instant=Instant.parse("2026-12-06T00:00:00Z");
        var plan=planner.planProjectedListQuery(definition,List.of(new FilterCriterion("last_seen",SqlFilterOperator.GTE,instant)),null,List.of("name","last_seen"),25,0,"default");
        assertThat(plan.sql()).startsWith("SELECT name,last_seen FROM").doesNotContain("additional_data").doesNotContain("stack_trace");
        assertThat(plan.parameters()).contains(instant.atOffset(ZoneOffset.UTC));
        org.assertj.core.api.Assertions.assertThatThrownBy(()->planner.validateProjection(definition,List.of("stack_trace")))
                .isInstanceOf(BaobabValidationException.class);
    }

    @Test
    void anyOfTakesAnyNumberOfGroupsAndNoneMatchesNothing() {
        var definition = new BResourceDefinition("Transfer", "Transfer", "stock", "tabTransfer", true, "UUID",
                List.of(new BFieldDefinition("a", "sender", "Sender", BFieldType.DATA, FieldStorage.PHYSICAL, false, null, true, true),
                        new BFieldDefinition("b", "receiver", "Receiver", BFieldType.DATA, FieldStorage.PHYSICAL, false, null, true, true)));
        var sender = new FilterCriterion("sender", SqlFilterOperator.EQ, "North");
        var receiver = new FilterCriterion("receiver", SqlFilterOperator.EQ, "South");
        var mine = new FilterCriterion("owner", SqlFilterOperator.EQ, "ana");

        var plan = planner.planCountQuery(definition, List.of(FilterCriterion.anyOf(List.of(sender), List.of(receiver), List.of(mine))), "default");
        assertThat(plan.sql()).endsWith("AND ((1 = 1 AND sender = ?) OR (1 = 1 AND receiver = ?) OR (1 = 1 AND owner = ?))");
        assertThat(plan.parameters()).containsExactly("default", "North", "South", "ana");
        assertThat(planner.planCountQuery(definition, List.of(FilterCriterion.anyOf()), "default").sql()).endsWith("AND (1 = 0)");
    }

    @Test
    void aRecentFilterReadsTheNewestRowsFirstThenAppliesTheRest() {
        var definition = new BResourceDefinition("Customer", "Customer", "crm", "tabCustomer", true, "UUID",
                List.of(new BFieldDefinition("a", "full_name", "Full Name", BFieldType.DATA, FieldStorage.PHYSICAL, false, null, true, true)));
        var search = new FilterCriterion("full_name", SqlFilterOperator.ILIKE, "%zq%");
        var recent = new FilterCriterion("id", SqlFilterOperator.RECENT, 10_000);

        var plan = planner.planListQuery(definition, List.of(search, recent), null, 20, 0, "default");
        assertThat(plan.sql()).startsWith("SELECT * FROM (SELECT * FROM \"tabCustomer\" WHERE tenant_id = ? ORDER BY modified_at DESC, created_at DESC LIMIT ?) recent_rows WHERE 1 = 1");
        assertThat(plan.sql()).doesNotContain("recent_rows WHERE 1 = 1 AND tenant_id");
        assertThat(plan.parameters()).startsWith("default", 10_000);
        assertThat(planner.planListQuery(definition, List.of(search), null, 20, 0, "default").sql()).doesNotContain("recent_rows");
    }

    @Test
    void aCappedCountStopsReadingAtTheCap() {
        var definition = new BResourceDefinition("Transfer", "Transfer", "stock", "tabTransfer", true, "UUID",
                List.of(new BFieldDefinition("a", "sender", "Sender", BFieldType.DATA, FieldStorage.PHYSICAL, false, null, true, true)));
        var plan = planner.planCountQuery(definition, List.of(new FilterCriterion("sender", SqlFilterOperator.EQ, "North")), "default", 1001);
        assertThat(plan.sql()).startsWith("SELECT COUNT(*) FROM (SELECT 1 AS one FROM ").endsWith(" LIMIT 1001) capped");
        assertThat(plan.parameters()).containsExactly("default", "North");
    }

    @Test
    void shouldBuildTenantScopedQueryForPhysicalAndJsonbFilters() {
        BResourceDefinition definition = new BResourceDefinition(
                "Task",
                "Task",
                "task",
                "tabTask",
                true,
                "TSK-{YYYY}-{#####}",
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
                .contains("SELECT * FROM \"tabTask\"")
                .contains("tenant_id = ?")
                .contains("status = ?")
                .contains("additional_data ->> 'description' LIKE ?")
                .contains("ORDER BY modified_at DESC, created_at DESC, id DESC LIMIT ? OFFSET ?");
        assertThat(plan.parameters()).containsExactly("tenant-a", "Open", "%follow up%", 20, 0);
    }

    @Test
    void shouldUseH2JsonValueSyntaxForJsonbFilters() {
        BResourceDefinition definition = new BResourceDefinition(
                "Task",
                "Task",
                "task",
                "tabTask",
                true,
                "TSK-{YYYY}-{#####}",
                List.of(
                        new BFieldDefinition("task-description", "description", "Description", BFieldType.TEXT,
                                FieldStorage.JSONB, false, null, false, false)
                )
        );

        ListQueryPlan plan = new BaobabListQueryPlanner(BaobabSqlDialect.H2).planListQuery(
                definition,
                List.of(new FilterCriterion("description", SqlFilterOperator.LIKE, "%follow up%")),
                20,
                0,
                "tenant-a"
        );

        assertThat(plan.sql()).contains("BAOBAB_JSON_TEXT(additional_data, 'description') LIKE ?");
    }

    @Test
    void shouldPrepareInsertStatementBySplittingPhysicalAndJsonbFields() {
        BResourceDefinition definition = new BResourceDefinition(
                "Task",
                "Task",
                "task",
                "tabTask",
                true,
                "TSK-{YYYY}-{#####}",
                List.of(
                        new BFieldDefinition("task-subject", "subject", "Subject", BFieldType.DATA, FieldStorage.PHYSICAL, true, null, true, true),
                        new BFieldDefinition("task-status", "status", "Status", BFieldType.SELECT, FieldStorage.PHYSICAL, true, "Open", true, true),
                        new BFieldDefinition("task-priority", "priority", "Priority", BFieldType.SELECT, FieldStorage.PHYSICAL, true, "Medium", true, true),
                        new BFieldDefinition("task-description", "description", "Description", BFieldType.TEXT, FieldStorage.JSONB, false, null, false, false),
                        new BFieldDefinition("task-assigned-to", "assigned_to", "Assigned To", BFieldType.LINK, FieldStorage.JSONB, false, null, false, false)
                )
        );

        BaseBResource resource = new BaseBResource();
        resource.setId(UUID.fromString("b51977ca-fc34-4ef6-8b17-9f94d2fc32a7"));
        resource.setName("TSK-2026-00001");
        resource.setTenantId("tenant-a");
        resource.setOwner("demo@example.com");
        resource.setCreatedAt(Instant.parse("2026-05-27T10:15:30Z"));
        resource.setModifiedAt(Instant.parse("2026-05-27T10:15:30Z"));
        resource.setDocstatus(0);
        resource.setDynamicValue("subject", "Task subject");
        resource.setDynamicValue("status", "Open");
        resource.setDynamicValue("priority", "Medium");
        resource.setDynamicValue("description", "Review customer onboarding flow");
        resource.setDynamicValue("assigned_to", "operator@example.com");

        BaobabDB baobabDB = new BaobabDB(JsonMapper.builderWithJackson2Defaults().build(), planner);
        PreparedInsertStatement statement = baobabDB.prepareInsert(definition, resource);

        assertThat(statement.sql())
                .contains("INSERT INTO \"tabTask\"")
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

    @Test
    void shouldBuildExistsQueryForLinkDotNotationFilters() {
        InMemoryBResourceRegistry registry = new InMemoryBResourceRegistry();
        registry.register(new BResourceDefinition(
                "Merchant",
                "Merchant",
                "crm",
                "tabMerchant",
                true,
                "MER-{#####}",
                List.of(
                        new BFieldDefinition("merchant-status", "status", "Status", BFieldType.SELECT,
                                FieldStorage.PHYSICAL, true, null, true, true))));
        BResourceDefinition vendorDefinition = new BResourceDefinition(
                "Vendor",
                "Vendor",
                "crm",
                "tabVendor",
                true,
                "VND-{#####}",
                List.of(
                        new BFieldDefinition("vendor-merchant", "merchant", "Merchant", BFieldType.LINK,
                                FieldStorage.PHYSICAL, false, null, true, true, "Merchant")));

        ListQueryPlan plan = new BaobabListQueryPlanner(registry).planListQuery(
                vendorDefinition,
                List.of(new FilterCriterion("merchant.status", SqlFilterOperator.EQ, "Active")),
                10,
                0,
                "tenant-a");

        assertThat(plan.sql())
                .contains("EXISTS (SELECT 1 FROM \"tabMerchant\" rel")
                .contains("rel.id = \"tabVendor\".merchant")
                .contains("rel.status = ?");
        assertThat(plan.parameters()).containsExactly("tenant-a", "tenant-a", "Active", 10, 0);
    }

    @Test
    void shouldBuildExistsQueryForChildTableDotNotationFilters() {
        InMemoryBResourceRegistry registry = new InMemoryBResourceRegistry();
        registry.register(new BResourceDefinition(
                "SalesInvoiceItem",
                "Sales Invoice Item",
                "sales",
                "tabSalesInvoiceItem",
                true,
                "SII-{#####}",
                List.of(
                        new BFieldDefinition("item-code", "item_code", "Item Code", BFieldType.DATA,
                                FieldStorage.PHYSICAL, true, null, true, true))));
        BResourceDefinition invoiceDefinition = new BResourceDefinition(
                "SalesInvoice",
                "Sales Invoice",
                "sales",
                "tabSalesInvoice",
                true,
                "SINV-{#####}",
                List.of(
                        new BFieldDefinition("invoice-items", "items", "Items", BFieldType.TABLE,
                                FieldStorage.JSONB, false, null, false, false, "SalesInvoiceItem")));

        ListQueryPlan plan = new BaobabListQueryPlanner(registry).planListQuery(
                invoiceDefinition,
                List.of(new FilterCriterion("items.item_code", SqlFilterOperator.EQ, "ITEM-001")),
                10,
                0,
                "tenant-a");

        assertThat(plan.sql())
                .contains("EXISTS (SELECT 1 FROM \"tabSalesInvoiceItem\" child")
                .contains("child.parent_id = \"tabSalesInvoice\".id")
                .contains("child.parentfield = ?")
                .contains("child.item_code = ?");
        assertThat(plan.parameters()).containsExactly("tenant-a", "items", "tenant-a", "ITEM-001", 10, 0);
    }

    @Test
    void sortsByAFieldThenNewestFirstAndCountsWithTheSameFilters() {
        BResourceDefinition definition = new BResourceDefinition("Task", "Task", "task", "tabTask", true, null, List.of(
                new BFieldDefinition("task-subject", "subject", "Subject", BFieldType.DATA, FieldStorage.PHYSICAL, true, null, true, true),
                new BFieldDefinition("task-notes", "notes", "Notes", BFieldType.TEXT, FieldStorage.JSONB, false, null, false, false),
                new BFieldDefinition("task-items", "items", "Items", BFieldType.TABLE, FieldStorage.JSONB, false, null, false, false)));
        List<FilterCriterion> filters = List.of(
                new FilterCriterion("subject", SqlFilterOperator.ILIKE, "%North%"),
                new FilterCriterion("notes", SqlFilterOperator.NE, "x"),
                new FilterCriterion("subject", SqlFilterOperator.NE, null));

        ListQueryPlan list = planner.planListQuery(definition, filters, ListOrder.descending("notes"), 10, 20, "tenant-a");
        ListQueryPlan count = planner.planCountQuery(definition, filters, "tenant-a");

        assertThat(list.sql())
                .contains("LOWER(subject) LIKE ?")
                .contains("(additional_data ->> 'notes' IS NULL OR additional_data ->> 'notes' <> ?)")
                .contains("subject IS NOT NULL")
                .endsWith("ORDER BY additional_data ->> 'notes' DESC NULLS LAST, modified_at DESC, created_at DESC, id DESC LIMIT ? OFFSET ?");
        assertThat(list.parameters()).containsExactly("tenant-a", "%north%", "x", 10, 20);
        assertThat(count.sql()).startsWith("SELECT COUNT(*) FROM \"tabTask\"").doesNotContain("ORDER BY");
        assertThat(count.parameters()).containsExactly("tenant-a", "%north%", "x");
        org.assertj.core.api.Assertions.assertThatThrownBy(() ->
                planner.planListQuery(definition, List.of(), ListOrder.ascending("items"), 10, 0, "tenant-a"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void underATreeRecordFewSortedRowsAreSortedAloneAndUnitsBindAsOneArray() {
        InMemoryBResourceRegistry registry = new InMemoryBResourceRegistry();
        BResourceDefinition unit = new BResourceDefinition("Unit", "Unit", "org", "tabUnit", true, "UUID",
                List.of(new BFieldDefinition("u-parent", "parent", "Parent", BFieldType.LINK, FieldStorage.PHYSICAL, false, null, true, true, "Unit")))
                .withTree(new BTreeSettings("parent", null, null, null, null, null, null));
        registry.register(unit);
        BResourceDefinition stint = new BResourceDefinition("Stint", "Stint", "org", "tabStint", true, "UUID",
                List.of(new BFieldDefinition("s-unit", "unit", "Unit", BFieldType.LINK, FieldStorage.PHYSICAL, false, null, true, true, "Unit"),
                        new BFieldDefinition("s-from", "from_date", "From", BFieldType.DATE, FieldStorage.PHYSICAL, false, null, true, true)));
        UUID top = UUID.randomUUID();
        UUID below = UUID.randomUUID();
        record Spot(UUID id, String below) implements BaobabListQueryPlanner.TreeLocator.Place {}
        AtomicBoolean few = new AtomicBoolean(true);
        BaobabListQueryPlanner planner = new BaobabListQueryPlanner(registry, BaobabSqlDialect.POSTGRESQL);
        planner.treeLocator(new BaobabListQueryPlanner.TreeLocator<Spot>() {
            public Optional<Spot> locate(BResourceDefinition definition, String tenantId, String nameOrId) {
                return Optional.of(new Spot(top, "/" + top + "/"));
            }
            public Optional<List<UUID>> idsUnder(BResourceDefinition definition, String tenantId, Place place, int max) {
                return Optional.of(List.of(below));
            }
            public boolean fewRows(String select, List<Object> parameters, int max) {
                return few.get();
            }
        });
        List<FilterCriterion> filters = List.of(new FilterCriterion("unit", SqlFilterOperator.DESCENDANT_OF_OR_SELF, top.toString()));

        ListQueryPlan sorted = planner.planListQuery(stint, filters, ListOrder.ascending("from_date"), 20, 0, "t");
        assertThat(sorted.sql()).startsWith("SELECT * FROM (SELECT * FROM").contains("unit = ANY (CAST(? AS uuid[]))")
                .contains(" OFFSET 0) few ORDER BY from_date ASC");
        assertThat(sorted.parameters()).contains("{" + below + "," + top + "}");

        few.set(false);
        assertThat(planner.planListQuery(stint, filters, ListOrder.ascending("from_date"), 20, 0, "t").sql())
                .doesNotContain("OFFSET 0) few");
    }
}
