package com.baobab.core.audit;

import com.baobab.core.document.GenericDocument;
import com.baobab.core.hooks.HookContext;
import com.baobab.core.hooks.HookEvent;
import com.baobab.core.hooks.HookManager;
import com.baobab.core.metadata.BFieldDefinition;
import com.baobab.core.metadata.BFieldType;
import com.baobab.core.metadata.BResourceDefinition;
import com.baobab.core.metadata.BResourceRegistry;
import com.baobab.core.metadata.FieldStorage;
import com.baobab.core.persistence.BaobabDB;
import com.baobab.core.persistence.SaveOptions;
import com.baobab.core.security.TenantContext;
import com.baobab.core.security.TenantExecution;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.mockito.ArgumentCaptor;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AuditTrailServiceTest {

    @AfterEach
    void tearDown() {
        TenantContext.clear();
    }

    @Test
    void shouldPersistVersionDocumentForTrackedChanges() {
        TenantContext.setCurrent(new TenantExecution("tenant-a", "alice", Set.of("Manager"), false));

        HookManager hookManager = new HookManager(new com.baobab.core.hooks.AsyncHookDispatcher(Runnable::run));
        BResourceRegistry registry = mock(BResourceRegistry.class);
        BaobabDB baobabDB = mock(BaobabDB.class);
        BResourceDefinition invoiceDefinition = new BResourceDefinition(
                "SalesInvoice",
                "Sales Invoice",
                "core",
                "tabSalesInvoice",
                true,
                "SINV-{#####}",
                true,
                List.of(
                        new BFieldDefinition("customer", "customer", "Customer", BFieldType.DATA, FieldStorage.PHYSICAL,
                                true, null, true, true),
                        new BFieldDefinition("remarks", "remarks", "Remarks", BFieldType.TEXT, FieldStorage.JSONB,
                                false, null, false, false)));
        BResourceDefinition versionDefinition = new BResourceDefinition(
                "Version",
                "Version",
                "core",
                "tabVersion",
                true,
                "UUID",
                List.of(
                        new BFieldDefinition("version-ref-document-type", "ref_type", "Reference Document Type",
                                BFieldType.DATA, FieldStorage.PHYSICAL, true, null, true, true),
                        new BFieldDefinition("version-ref-id", "ref_id", "Reference Id",
                                BFieldType.DATA, FieldStorage.PHYSICAL, true, null, true, true),
                        new BFieldDefinition("version-changed-by", "changed_by", "Changed By",
                                BFieldType.DATA, FieldStorage.PHYSICAL, true, null, true, true),
                        new BFieldDefinition("version-changes", "changes", "Changes",
                                BFieldType.TEXT, FieldStorage.JSONB, true, null, false, false)));

        when(registry.getRequired("SalesInvoice")).thenReturn(invoiceDefinition);
        when(registry.getRequired("Version")).thenReturn(versionDefinition);

        new AuditTrailService(hookManager, registry, baobabDB, new com.baobab.core.metrics.InMemoryBaobabMetrics());

        GenericDocument oldDoc = new GenericDocument();
        UUID documentId = UUID.fromString("11111111-1111-1111-1111-111111111111");
        oldDoc.setId(documentId);
        oldDoc.setName("SINV-0001");
        oldDoc.setTenantId("tenant-a");
        oldDoc.getData().put("customer", "Acme");
        oldDoc.getData().put("remarks", "old");

        GenericDocument newDoc = new GenericDocument();
        newDoc.setId(documentId);
        newDoc.setName("SINV-0001");
        newDoc.setTenantId("tenant-a");
        newDoc.getData().put("customer", "Globex");
        newDoc.getData().put("remarks", "new");

        HookContext context = HookContext.fromTenantContext(
                newDoc,
                oldDoc,
                HookEvent.AFTER_SAVE,
                Map.of("documentType", "SalesInvoice"));

        hookManager.fire("SalesInvoice", HookEvent.AFTER_SAVE, newDoc, context);

        ArgumentCaptor<GenericDocument> captor = ArgumentCaptor.forClass(GenericDocument.class);
        verify(baobabDB).save(eq(versionDefinition), captor.capture(), eq(SaveOptions.appendOnlyInsert()));
        GenericDocument versionDocument = captor.getValue();

        assertThat(versionDocument.getId()).isNotNull();
        assertThat(versionDocument.getName()).isNotBlank();
        assertThat(versionDocument.getTenantId()).isEqualTo("tenant-a");
        assertThat(versionDocument.getData())
                .containsEntry("ref_type", "SalesInvoice")
                .containsEntry("ref_id", documentId)
                .containsEntry("changed_by", "alice");
        assertThat(versionDocument.getData().get("changes"))
                .isEqualTo(Map.of(
                        "customer", Map.of("old", "Acme", "new", "Globex"),
                        "remarks", Map.of("old", "old", "new", "new")));
    }

    @Test
    @Timeout(15)
    void shouldPreserveTenantContextWhenVersioningRunsAsync() {
        TenantContext.setCurrent(new TenantExecution("tenant-a", "alice", Set.of("Manager"), false));

        HookManager hookManager = new HookManager(new com.baobab.core.hooks.AsyncHookDispatcher(Runnable::run));
        BResourceRegistry registry = mock(BResourceRegistry.class);
        BaobabDB baobabDB = mock(BaobabDB.class);
        AtomicReference<String> seenTenant = new AtomicReference<>();
        AtomicReference<String> seenActor = new AtomicReference<>();

        BResourceDefinition invoiceDefinition = new BResourceDefinition(
                "SalesInvoice",
                "Sales Invoice",
                "core",
                "tabSalesInvoice",
                true,
                "SINV-{#####}",
                true,
                List.of(new BFieldDefinition(
                        "customer",
                        "customer",
                        "Customer",
                        BFieldType.DATA,
                        FieldStorage.PHYSICAL,
                        true,
                        null,
                        true,
                        true)));
        BResourceDefinition versionDefinition = new BResourceDefinition(
                "Version",
                "Version",
                "core",
                "tabVersion",
                true,
                "UUID",
                List.of());

        when(registry.getRequired("SalesInvoice")).thenReturn(invoiceDefinition);
        when(registry.getRequired("Version")).thenReturn(versionDefinition);
        when(baobabDB.save(eq(versionDefinition), org.mockito.ArgumentMatchers.any(GenericDocument.class), eq(SaveOptions.appendOnlyInsert())))
                .thenAnswer(invocation -> {
                    seenTenant.set(TenantContext.requireTenantId());
                    seenActor.set(TenantContext.requireCurrent().userId());
                    return invocation.getArgument(1);
                });

        new AuditTrailService(hookManager, registry, baobabDB, new com.baobab.core.metrics.InMemoryBaobabMetrics());

        GenericDocument oldDoc = new GenericDocument();
        UUID documentId = UUID.fromString("11111111-1111-1111-1111-111111111111");
        oldDoc.setId(documentId);
        oldDoc.setName("SINV-0001");
        oldDoc.setTenantId("tenant-a");
        oldDoc.getData().put("customer", null);

        GenericDocument newDoc = new GenericDocument();
        newDoc.setId(documentId);
        newDoc.setName("SINV-0001");
        newDoc.setTenantId("tenant-a");
        newDoc.getData().put("customer", "Globex");

        HookContext context = HookContext.fromTenantContext(
                newDoc,
                oldDoc,
                HookEvent.AFTER_SAVE,
                Map.of("documentType", "SalesInvoice"));

        hookManager.fire("SalesInvoice", HookEvent.AFTER_SAVE, newDoc, context);

        assertThat(seenTenant.get()).isEqualTo("tenant-a");
        assertThat(seenActor.get()).isEqualTo("alice");
        ArgumentCaptor<GenericDocument> version = ArgumentCaptor.forClass(GenericDocument.class);
        verify(baobabDB).save(eq(versionDefinition), version.capture(), eq(SaveOptions.appendOnlyInsert()));
        Map<?, ?> changes = (Map<?, ?>) version.getValue().getData().get("changes");
        Map<?, ?> customer = (Map<?, ?>) changes.get("customer");
        assertThat(customer.get("old")).isNull();
        assertThat(customer.get("new")).isEqualTo("Globex");
    }

    @Test
    void shouldSkipAuditWhenTrackingDisabledOrNoOldDocument() {
        TenantContext.setCurrent(new TenantExecution("tenant-a", "alice", Set.of("Manager"), false));

        HookManager hookManager = new HookManager(new com.baobab.core.hooks.AsyncHookDispatcher(Runnable::run));
        BResourceRegistry registry = mock(BResourceRegistry.class);
        BaobabDB baobabDB = mock(BaobabDB.class);
        BResourceDefinition invoiceDefinition = new BResourceDefinition(
                "SalesInvoice",
                "Sales Invoice",
                "core",
                "tabSalesInvoice",
                true,
                "SINV-{#####}",
                false,
                List.of());

        when(registry.getRequired("SalesInvoice")).thenReturn(invoiceDefinition);

        new AuditTrailService(hookManager, registry, baobabDB, new com.baobab.core.metrics.InMemoryBaobabMetrics());

        GenericDocument newDoc = new GenericDocument();
        newDoc.setName("SINV-0001");
        newDoc.setTenantId("tenant-a");

        HookContext context = HookContext.fromTenantContext(
                newDoc,
                null,
                HookEvent.AFTER_SAVE,
                Map.of("documentType", "SalesInvoice"));

        hookManager.fire("SalesInvoice", HookEvent.AFTER_SAVE, newDoc, context);

        verify(baobabDB, never()).save(eq(invoiceDefinition), org.mockito.ArgumentMatchers.any());
    }

    @org.junit.jupiter.api.Test
    void aNumberReadBackWithADecimalIsNotAChange() {
        org.junit.jupiter.api.Assertions.assertTrue(AuditTrailService.sameNumber(2, 2.0));
        org.junit.jupiter.api.Assertions.assertTrue(AuditTrailService.sameNumber(new java.math.BigDecimal("2.50"), 2.5d));
        org.junit.jupiter.api.Assertions.assertFalse(AuditTrailService.sameNumber(2, 3));
        org.junit.jupiter.api.Assertions.assertFalse(AuditTrailService.sameNumber("2", 2));
    }
}
