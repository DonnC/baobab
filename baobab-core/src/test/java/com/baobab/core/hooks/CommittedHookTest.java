package com.baobab.core.hooks;

import com.baobab.core.document.GenericDocument;
import com.baobab.core.security.TenantContext;
import com.baobab.core.security.TenantExecution;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import static org.assertj.core.api.Assertions.assertThat;

class CommittedHookTest {
    @AfterEach
    void cleanup() {
        TransactionSynchronizationManager.clear();
        TenantContext.clear();
    }

    @Test
    void asyncEffectsWaitForCommitAndPreserveCallingTenant() {
        TenantContext.setCurrent(new TenantExecution("tenant-a", "alice", Set.of(), false));
        TransactionSynchronizationManager.initSynchronization();
        TransactionSynchronizationManager.setActualTransactionActive(true);
        var calls = new AtomicInteger();
        var manager = new HookManager(new AsyncHookDispatcher(Runnable::run));
        manager.registerSystemAsyncHook(HookEvent.AFTER_SAVE, (doc, ctx) -> {
            assertThat(TenantContext.requireTenantId()).isEqualTo("tenant-a");
            calls.incrementAndGet();
        });
        var document = new GenericDocument();
        manager.fire("Task", HookEvent.AFTER_SAVE, document,
                HookContext.fromTenantContext(document, null, HookEvent.AFTER_SAVE, Map.of()));
        assertThat(calls.get()).isZero();
        TransactionSynchronizationManager.getSynchronizations().forEach(TransactionSynchronization::afterCommit);
        assertThat(calls.get()).isEqualTo(1);
        assertThat(TenantContext.requireTenantId()).isEqualTo("tenant-a");
    }

    @Test
    void rolledBackTransactionDoesNotDispatchAsyncEffects() {
        TransactionSynchronizationManager.initSynchronization();
        TransactionSynchronizationManager.setActualTransactionActive(true);
        var calls = new AtomicInteger();
        var manager = new HookManager(new AsyncHookDispatcher(Runnable::run));
        manager.registerSystemAsyncHook(HookEvent.AFTER_SAVE, (doc, ctx) -> calls.incrementAndGet());
        manager.fire("Task", HookEvent.AFTER_SAVE, new GenericDocument(), HookContext.fromTenantContext(Map.of()));
        TransactionSynchronizationManager.getSynchronizations().forEach(sync -> sync.afterCompletion(TransactionSynchronization.STATUS_ROLLED_BACK));
        assertThat(calls.get()).isZero();
    }
}
