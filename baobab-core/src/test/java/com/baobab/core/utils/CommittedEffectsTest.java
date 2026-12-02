package com.baobab.core.utils;

import com.baobab.core.security.TenantContext;
import com.baobab.core.security.TenantExecution;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

class CommittedEffectsTest {
    @Test void anEffectRunsInTheTenantThatRegisteredItEvenWhenTheCommitComesLater() {
        var transactions = new TransactionTemplate(new DataSourceTransactionManager(
                new DriverManagerDataSource("jdbc:h2:mem:" + UUID.randomUUID(), "sa", "")));
        var seen = new AtomicReference<String>();
        // The tenant block ends inside the transaction; the commit, and so the effect, comes after it.
        transactions.executeWithoutResult(status -> TenantContext.runAs(new TenantExecution("tenant-x", "someone", Set.of(), false),
                () -> CommittedEffects.run(() -> seen.set(TenantContext.requireTenantId()))));
        assertThat(seen.get()).isEqualTo("tenant-x");
        assertThat(TenantContext.current()).as("the tenant does not leak out of the effect").isEmpty();
    }
}
