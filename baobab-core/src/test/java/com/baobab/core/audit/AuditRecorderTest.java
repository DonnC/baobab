package com.baobab.core.audit;

import com.baobab.core.document.BaobabDocument;
import com.baobab.core.metadata.*;
import com.baobab.core.persistence.*;
import com.baobab.core.security.*;
import com.baobab.core.metrics.InMemoryBaobabMetrics;
import com.baobab.core.utils.BaobabConstants;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.*;
import java.util.*;
import java.util.concurrent.*;
import org.springframework.transaction.support.TransactionSynchronization;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class AuditRecorderTest {
    private final BaobabDB db=mock(BaobabDB.class);
    private final BResourceRegistry registry=mock(BResourceRegistry.class);
    private final InMemoryBaobabMetrics metrics=new InMemoryBaobabMetrics();
    private AuditRecorder recorder(Executor executor) {
        when(registry.getRequired(BaobabConstants.Resources.AUDIT_EVENT)).thenReturn(mock(BResourceDefinition.class));
        var manager=mock(PlatformTransactionManager.class);
        when(manager.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
        return new AuditRecorder(db,registry,null,executor,metrics,manager);
    }
    @Test void defaultsToDetachedWritesWithFrozenIdentityAndWorkerContextCleanup() {
        var pending=new ArrayList<Runnable>(); var recorder=recorder(pending::add);
        String id=TenantContext.callAs(new TenantExecution("tenant-a","alice",Set.of(),false),
                ()->recorder.record("app.reviewed","Task","task-id"));
        verifyNoInteractions(db);assertThat(id).isNotBlank();assertThat(pending).hasSize(1);
        TenantContext.runAs(new TenantExecution("tenant-b","bob",Set.of(),false),()->{
            pending.get(0).run(); assertThat(TenantContext.requireCurrent().userId()).isEqualTo("bob");
        });
        var document=ArgumentCaptor.forClass(BaobabDocument.class);
        verify(db).save(any(),document.capture(),any());
        assertThat(document.getValue().getTenantId()).isEqualTo("tenant-a");
        assertThat(document.getValue().fieldValue(AuditFields.ACTOR)).isEqualTo("alice");
    }
    @Test void submitsOnlyAfterCommitAndNeverForARollback() {
        var pending=new ArrayList<Runnable>(); var recorder=recorder(pending::add);
        TransactionSynchronizationManager.initSynchronization();
        TransactionSynchronizationManager.setActualTransactionActive(true);
        try {
            TenantContext.runAs(new TenantExecution("tenant-a","alice",Set.of(),false),()->recorder.record("app.changed","Task","task-id"));
            assertThat(pending).isEmpty();
            TransactionSynchronizationUtils.triggerAfterCompletion(TransactionSynchronization.STATUS_ROLLED_BACK);
            assertThat(pending).isEmpty();
        } finally {TransactionSynchronizationManager.clear();}
        TransactionSynchronizationManager.initSynchronization();TransactionSynchronizationManager.setActualTransactionActive(true);
        try {
            TenantContext.runAs(new TenantExecution("tenant-a","alice",Set.of(),false),()->recorder.record("app.changed","Task","task-id"));
            TransactionSynchronizationUtils.triggerAfterCommit();assertThat(pending).hasSize(1);
        } finally {TransactionSynchronizationManager.clear();}
    }
    @Test void saturationDoesNotWriteOnTheCallerAndCountsDroppedEvidence() {
        var recorder=recorder(task->{throw new RejectedExecutionException("full");});
        assertThatCode(()->TenantContext.runAs(new TenantExecution("tenant-a","alice",Set.of(),false),
                ()->recorder.record("app.changed","Task","task-id"))).doesNotThrowAnyException();
        verifyNoInteractions(db);
        assertThat(metrics.snapshot().values()).anySatisfy(metric->assertThat(metric.count()).isEqualTo(1));
    }
}
