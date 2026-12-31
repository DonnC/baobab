package com.baobab.core.siteevent;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.baobab.core.exception.BaobabValidationException;
import com.baobab.core.security.TenantContext;
import com.baobab.core.security.TenantExecution;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

class BaobabSiteEventsTest {

    private final MemorySiteEventTransport wire = new MemorySiteEventTransport();
    private final BaobabSiteEvents serverA = new BaobabSiteEvents(wire);
    private final BaobabSiteEvents serverB = new BaobabSiteEvents(wire);

    @AfterEach
    void leave() {
        TenantContext.clear();
    }

    @Test
    void everyServerReceivesItInItsWorkspaceAndKnowsWhoSentIt() throws Exception {
        LinkedBlockingQueue<Object[]> onA = new LinkedBlockingQueue<>();
        LinkedBlockingQueue<Object[]> onB = new LinkedBlockingQueue<>();
        serverA.subscribe("billing.rates-changed", e -> onA.add(new Object[] {e, TenantContext.requireTenantId()}));
        serverB.subscribe("billing.rates-changed", e -> onB.add(new Object[] {e, TenantContext.requireTenantId()}));
        TenantContext.setCurrent(new TenantExecution("alpha", "u1", Set.of(), false));
        serverA.publish("billing.rates-changed", Map.of("pair", "USD-ZWG"));

        Object[] a = onA.poll(2, TimeUnit.SECONDS);
        Object[] b = onB.poll(2, TimeUnit.SECONDS);
        assertThat(((SiteEvent) a[0]).fromHere()).isTrue();
        assertThat(((SiteEvent) b[0]).fromHere()).isFalse();
        assertThat(((SiteEvent) b[0]).text("pair")).isEqualTo("USD-ZWG");
        assertThat(((SiteEvent) b[0]).workspace()).isEqualTo("alpha");
        assertThat(b[1]).as("handler runs in the event's workspace").isEqualTo("alpha");
    }

    @Test
    void siteWideEventsHaveNoWorkspaceAndOtherTopicsAreIgnored() throws Exception {
        LinkedBlockingQueue<SiteEvent> got = new LinkedBlockingQueue<>();
        serverB.subscribe("a", got::add);
        TenantContext.setCurrent(new TenantExecution("alpha", "u1", Set.of(), false));
        serverA.publishSiteWide("a", Map.of("n", 1));
        serverA.publish("b", Map.of());
        SiteEvent event = got.poll(2, TimeUnit.SECONDS);
        assertThat(event.workspace()).isNull();
        assertThat(got.poll(200, TimeUnit.MILLISECONDS)).isNull();
    }

    @Test
    void aFailingHandlerDoesNotStopTheOthersAndClosingUnsubscribes() throws Exception {
        LinkedBlockingQueue<SiteEvent> got = new LinkedBlockingQueue<>();
        serverB.subscribe("t", e -> { throw new IllegalStateException("broken"); });
        AutoCloseable subscription = serverB.subscribe("t", got::add);
        serverA.publishSiteWide("t", Map.of());
        assertThat(got.poll(2, TimeUnit.SECONDS)).isNotNull();
        subscription.close();
        serverA.publishSiteWide("t", Map.of());
        assertThat(got.poll(200, TimeUnit.MILLISECONDS)).isNull();
    }

    @Test
    void messagesAreSmallAndTopicsAreChecked() {
        assertThatThrownBy(() -> serverA.publishSiteWide("t", Map.of("big", "x".repeat(20_000))))
                .isInstanceOf(BaobabValidationException.class);
        assertThatThrownBy(() -> serverA.subscribe("no spaces", e -> { })).isInstanceOf(BaobabValidationException.class);
    }

    @Test
    void afterCommitSendsOnlyOnceTheChangeCommits() throws Exception {
        LinkedBlockingQueue<SiteEvent> got = new LinkedBlockingQueue<>();
        serverB.subscribe("billing.rates-changed", got::add);
        TenantContext.setCurrent(new TenantExecution("alpha", "u1", Set.of(), false));
        serverA.publishAfterCommit("billing.rates-changed", Map.of("pair", "USD-ZWG"));   // no transaction: sent now
        assertThat(got.poll(2, TimeUnit.SECONDS).workspace()).isEqualTo("alpha");

        for (boolean commits : new boolean[] {true, false}) {
            org.springframework.transaction.support.TransactionSynchronizationManager.setActualTransactionActive(true);
            org.springframework.transaction.support.TransactionSynchronizationManager.initSynchronization();
            try {
                serverA.publishAfterCommit("billing.rates-changed", Map.of("pair", commits ? "commits" : "rolls back"));
                assertThat(got.poll(200, TimeUnit.MILLISECONDS)).as("nothing before the commit").isNull();
                for (var step : org.springframework.transaction.support.TransactionSynchronizationManager.getSynchronizations()) {
                    if (commits) step.afterCommit();
                    step.afterCompletion(commits ? 0 : 1);
                }
            } finally {
                org.springframework.transaction.support.TransactionSynchronizationManager.clearSynchronization();
                org.springframework.transaction.support.TransactionSynchronizationManager.setActualTransactionActive(false);
            }
            SiteEvent after = got.poll(commits ? 2_000 : 300, TimeUnit.MILLISECONDS);
            if (commits) assertThat(after.text("pair")).isEqualTo("commits");
            else assertThat(after).as("a rolled-back change sends nothing").isNull();
        }
    }
}
