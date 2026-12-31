package com.baobab.server.workflow;

import com.baobab.core.document.GenericDocument;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The engine's own state write passes the guard for that one record only, never for records its hooks save. */
class WorkflowEngineWritingTest {
    @Test
    void onlyTheRecordBeingWrittenIsLetThrough() {
        GenericDocument request = new GenericDocument();
        request.setId(UUID.randomUUID());
        GenericDocument order = new GenericDocument();
        order.setId(UUID.randomUUID());
        WorkflowEngine.WRITING.set(WorkflowEngine.writingKey("PurchaseRequest", request.getId()));
        try {
            assertTrue(WorkflowEngine.writing("PurchaseRequest", request));
            assertFalse(WorkflowEngine.writing("PurchaseOrder", order));
            assertFalse(WorkflowEngine.writing("PurchaseRequest", order));
        } finally {
            WorkflowEngine.WRITING.remove();
        }
        assertFalse(WorkflowEngine.writing("PurchaseRequest", request));
    }
}
