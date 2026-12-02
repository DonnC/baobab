package com.baobab.core.utils;

import com.baobab.core.security.TenantContext;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Non-durable side effects: commit first, discard on rollback. No transaction means run now. */
public final class CommittedEffects {
    private CommittedEffects() {}

    public static void run(Runnable effect) {
        if (TransactionSynchronizationManager.isActualTransactionActive()
                && TransactionSynchronizationManager.isSynchronizationActive()) {
            // The transaction may commit after the caller's tenant block has ended, for example when a
            // listener's own transaction wraps it. Run the effect in the tenant that registered it.
            var execution = TenantContext.current().orElse(null);
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    if (execution == null || TenantContext.current().filter(execution::equals).isPresent()) effect.run();
                    else TenantContext.runAs(execution, effect);
                }
            });
        } else {
            effect.run();
        }
    }
}
