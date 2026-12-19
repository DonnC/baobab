package com.baobab.core.service;

import com.baobab.core.controller.ControllerRegistry;
import com.baobab.core.document.BaobabDocument;
import com.baobab.core.document.GenericDocument;
import com.baobab.core.hooks.HookManager;
import com.baobab.core.metadata.BFieldDefinition;
import com.baobab.core.metadata.BFieldType;
import com.baobab.core.metadata.BResourceDefinition;
import com.baobab.core.metadata.BResourceRegistry;
import com.baobab.core.metadata.FieldStorage;
import com.baobab.core.metadata.InMemoryBResourceRegistry;
import com.baobab.core.naming.InMemorySequenceValueStore;
import com.baobab.core.naming.NamingService;
import com.baobab.core.persistence.BaobabDB;
import com.baobab.core.persistence.BaobabListQueryPlanner;
import com.baobab.core.security.TenantContext;
import com.baobab.core.security.TenantExecution;
import tools.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Method;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Unit tests for GenericDocumentService (was BaseDocumentService).
 * These tests validate the core document lifecycle operations using the
 * planning-only BaobabDB (no JDBC) to avoid integration concerns.
 */
class GenericDocumentServiceTest {

        private static final Clock FIXED_CLOCK = Clock.fixed(Instant.parse("2026-05-27T10:15:30Z"), ZoneOffset.UTC);

        @AfterEach
        void tearDown() {
                TenantContext.clear();
        }

        @Test
        void shouldPrepareInsertStatementWithTenantAndNamingCorrectly() {
                BResourceRegistry registry = new InMemoryBResourceRegistry();
                registry.register(salesInvoiceDefinition());
                // BaobabDB in offline (no-JDBC) mode for plan-only tests
                BaobabDB offlineDb = new BaobabDB(tools.jackson.databind.json.JsonMapper.builderWithJackson2Defaults().build(),
                                new BaobabListQueryPlanner());

                GenericDocument doc = new GenericDocument();
                doc.getData().put("customer", "Acme Corp");
                doc.getData().put("status", "Draft");
                doc.getData().put("currency", "USD");

                TenantContext.setCurrent(new TenantExecution("tenant-a", "user-1", Set.of("System Manager"), false));

                // Validate we can build an insert statement via BaobabDB without a real DB
                var def = registry.getRequired("SalesInvoice");
                var namingService = new NamingService(new InMemorySequenceValueStore(), FIXED_CLOCK);
                String name = namingService.nextName(def, "tenant-a");

                doc.setName(name);
                doc.setTenantId("tenant-a");
                doc.setOwner("user-1");
                doc.setCreatedAt(Instant.now(FIXED_CLOCK));
                doc.setModifiedAt(Instant.now(FIXED_CLOCK));
                doc.setDocstatus(0);

                var stmt = offlineDb.prepareInsert(def, doc);
                assertThat(stmt.sql()).contains("INSERT INTO \"tabSalesInvoice\"");
                assertThat(stmt.parameters()).contains("Acme Corp");
                assertThat(doc.getTenantId()).isEqualTo("tenant-a");
                assertThat(doc.getName()).isEqualTo("SINV-2026-00001");
        }

        @Test
        void shouldApplyMetadataDefinedDefaultsToMissingFields() {
                BResourceRegistry registry = new InMemoryBResourceRegistry();
                var def = salesInvoiceDefinition();
                registry.register(def);

                // Simulate applying defaults from field metadata
                GenericDocument doc = new GenericDocument();
                doc.getData().put("customer", "Acme Corp");
                // "status" and "currency" are missing, should come from field defaults

                for (BFieldDefinition field : def.fields()) {
                        if (field.defaultValue() != null && !doc.getData().containsKey(field.fieldname())) {
                                doc.getData().put(field.fieldname(), field.defaultValue());
                        }
                }

                assertThat(doc.getData()).containsEntry("status", "Draft");
                assertThat(doc.getData()).containsEntry("currency", "USD");
        }

        @Test
        void shouldHydrateBlankManagedLinkValueAsNull() {
                BResourceRegistry registry = new InMemoryBResourceRegistry();
                registry.register(projectDefinition());
                GenericDocumentService service = new GenericDocumentService(
                                new BaobabDB(tools.jackson.databind.json.JsonMapper.builderWithJackson2Defaults().build(), new BaobabListQueryPlanner()),
                                registry);
                service.objectMapper = tools.jackson.databind.json.JsonMapper.builderWithJackson2Defaults().build();

                LinkedProjectDocument document = new LinkedProjectDocument();
                service.hydrateDocument("Project", document, Map.of("task", ""));

                assertThat(document.getTask()).isNull();
        }

        @Test
        void shouldHydrateManagedLinkValueAsUuid() {
                BResourceRegistry registry = new InMemoryBResourceRegistry();
                registry.register(projectDefinition());
                GenericDocumentService service = new GenericDocumentService(
                                new BaobabDB(tools.jackson.databind.json.JsonMapper.builderWithJackson2Defaults().build(), new BaobabListQueryPlanner()),
                                registry);
                service.objectMapper = tools.jackson.databind.json.JsonMapper.builderWithJackson2Defaults().build();

                UUID taskId = UUID.fromString("11111111-1111-1111-1111-111111111111");
                LinkedProjectDocument document = new LinkedProjectDocument();
                service.hydrateDocument("Project", document, Map.of("task", taskId.toString()));

                assertThat(document.getTask()).isEqualTo(taskId);
        }

        @Test
        void shouldNormalizeBlankGenericManagedLinkValueToNull() {
                BResourceRegistry registry = new InMemoryBResourceRegistry();
                registry.register(projectDefinition());
                GenericDocumentService service = new GenericDocumentService(
                                new BaobabDB(tools.jackson.databind.json.JsonMapper.builderWithJackson2Defaults().build(), new BaobabListQueryPlanner()),
                                registry);
                service.objectMapper = tools.jackson.databind.json.JsonMapper.builderWithJackson2Defaults().build();

                GenericDocument document = new GenericDocument();
                document.setResourceType("Project");
                service.hydrateDocument("Project", document, Map.of("task", ""));

                assertThat(document.getData()).doesNotContainKey("task");
        }

        @Test
        void shouldPopulateGlobalSystemFieldsForNonTenantDocuments() throws Exception {
                BResourceRegistry registry = new InMemoryBResourceRegistry();
                BResourceDefinition definition = new BResourceDefinition(
                                "InstalledApp",
                                "Installed App",
                                "core",
                                "tabInstalledApp",
                                false,
                                "field:app_id",
                                false,
                                List.of(new BFieldDefinition(
                                                "installed-app-app-id",
                                                "app_id",
                                                "App ID",
                                                BFieldType.DATA,
                                                FieldStorage.PHYSICAL,
                                                true,
                                                null,
                                                true,
                                                true)));
                registry.register(definition);

                GenericDocumentService service = new GenericDocumentService(
                                new BaobabDB(tools.jackson.databind.json.JsonMapper.builderWithJackson2Defaults().build(), new BaobabListQueryPlanner()),
                                registry);
                service.objectMapper = tools.jackson.databind.json.JsonMapper.builderWithJackson2Defaults().build();

                GenericDocument document = new GenericDocument();
                document.setResourceType("InstalledApp");
                document.getData().put("app_id", "baobab-testapp");

                Method prepareForSave = DocumentService.class.getDeclaredMethod(
                                "prepareForSave",
                                BResourceDefinition.class,
                                BaobabDocument.class);
                prepareForSave.setAccessible(true);
                prepareForSave.invoke(service, definition, document);

                assertThat(document.getTenantId()).isEqualTo("default");
                assertThat(document.getOwner()).isEqualTo("baobab");
                assertThat(document.getCreatedBy()).isEqualTo("baobab");
                assertThat(document.getModifiedBy()).isEqualTo("baobab");
        }

        private static BResourceDefinition salesInvoiceDefinition() {
                return new BResourceDefinition(
                                "SalesInvoice",
                                "Sales Invoice",
                                "sales_invoice",
                                "tabSalesInvoice",
                                true,
                                "SINV-{YYYY}-{#####}",
                                List.of(
                                                new BFieldDefinition("sinv-customer", "customer", "Customer",
                                                                BFieldType.DATA, FieldStorage.PHYSICAL, true, null,
                                                                true, true),
                                                new BFieldDefinition("sinv-status", "status", "Status",
                                                                BFieldType.SELECT, FieldStorage.PHYSICAL, true, "Draft",
                                                                true, true),
                                                new BFieldDefinition("sinv-currency", "currency", "Currency",
                                                                BFieldType.DATA, FieldStorage.PHYSICAL, true, "USD",
                                                                true, true),
                                                new BFieldDefinition("sinv-total", "total_amount", "Total Amount",
                                                                BFieldType.CURRENCY, FieldStorage.PHYSICAL, false,
                                                                "0.0", false, false)));
        }

        private static BResourceDefinition projectDefinition() {
                return new BResourceDefinition(
                                "Project",
                                "Project",
                                "task",
                                "tabProject",
                                true,
                                "UUID",
                                false,
                                List.of(new BFieldDefinition(
                                                "project-task",
                                                "task",
                                                "Task",
                                                BFieldType.LINK,
                                                FieldStorage.PHYSICAL,
                                                false,
                                                null,
                                                false,
                                                false,
                                                "Task")));
        }

        private static final class LinkedProjectDocument extends BaobabDocument {
                private UUID task;

                public UUID getTask() {
                        return task;
                }

                public void setTask(UUID task) {
                        this.task = task;
                }
        }
}
