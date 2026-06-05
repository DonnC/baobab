package com.baobab.core.service;

import com.baobab.core.controller.ControllerRegistry;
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
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class BaseDocumentServiceTest {

        private static final Clock FIXED_CLOCK = Clock.fixed(Instant.parse("2026-05-27T10:15:30Z"), ZoneOffset.UTC);

        @AfterEach
        void tearDown() {
                TenantContext.clear();
        }

        @Test
        void shouldPrepareCreateUsingTenantNamingAndMetadataAwareInsertPlanning() {
                BResourceRegistry registry = new InMemoryBResourceRegistry();
                registry.register(salesInvoiceDefinition());
                BaseDocumentService service = new BaseDocumentService(
                                registry,
                                new BaobabListQueryPlanner(),
                                baobabDB(),
                                new NamingService(new InMemorySequenceValueStore(), FIXED_CLOCK),
                                new HookManager(),
                                new ControllerRegistry(),
                                FIXED_CLOCK);
                TenantContext.setCurrent(new TenantExecution("tenant-a", "user-1", Set.of("System Manager"), false));

                DocumentCreatePlan plan = service.prepareCreate("SalesInvoice", "demo@example.com", Map.of(
                                "customer", "Acme Corp",
                                "status", "Draft",
                                "currency", "USD"));

                assertThat(plan.document().getTenantId()).isEqualTo("tenant-a");
                assertThat(plan.document().getName()).isEqualTo("SINV-2026-00001");
                assertThat(plan.insertStatement().sql()).contains("INSERT INTO tabSalesInvoice");
                assertThat(plan.insertStatement().parameters()).contains("Acme Corp");
        }

        @Test
        void shouldRejectCreateWhenARequiredFieldIsMissing() {
                BResourceRegistry registry = new InMemoryBResourceRegistry();
                registry.register(salesInvoiceDefinition());
                BaseDocumentService service = new BaseDocumentService(
                                registry,
                                new BaobabListQueryPlanner(),
                                baobabDB(),
                                new NamingService(new InMemorySequenceValueStore(), FIXED_CLOCK),
                                new HookManager(),
                                new ControllerRegistry(),
                                FIXED_CLOCK);
                TenantContext.setCurrent(new TenantExecution("tenant-a", "user-1", Set.of("System Manager"), false));

                assertThatThrownBy(() -> service.prepareCreate("SalesInvoice", "demo@example.com", Map.of(
                                "status", "Draft")))
                                .isInstanceOf(IllegalArgumentException.class)
                                .hasMessageContaining("customer");
        }

        @Test
        void shouldApplyMetadataDefinedDefaultsDuringCreatePreparation() {
                BResourceRegistry registry = new InMemoryBResourceRegistry();
                registry.register(salesInvoiceDefinition());
                BaseDocumentService service = new BaseDocumentService(
                                registry,
                                new BaobabListQueryPlanner(),
                                baobabDB(),
                                new NamingService(new InMemorySequenceValueStore(), FIXED_CLOCK),
                                new HookManager(),
                                new ControllerRegistry(),
                                FIXED_CLOCK);
                TenantContext.setCurrent(new TenantExecution("tenant-a", "user-1", Set.of("System Manager"), false));

                DocumentCreatePlan plan = service.prepareCreate("SalesInvoice", "demo@example.com", Map.of(
                                "customer", "Acme Corp"));

                assertThat(plan.document().getData())
                                .containsEntry("status", "Draft")
                                .containsEntry("currency", "USD");
        }

        private static BResourceDefinition salesInvoiceDefinition() {
                return new BResourceDefinition(
                                "SalesInvoice",
                                "Sales Invoice",
                                "sales_invoice",
                                "tabSalesInvoice",
                                true,
                                "SINV-.YYYY.-.#####",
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

        private BaobabDB baobabDB() {
                return new BaobabDB(new ObjectMapper().findAndRegisterModules(), new BaobabListQueryPlanner());
        }
}
