package com.baobab.core.context;

import com.baobab.core.ai.BaobabAiExecution;
import com.baobab.core.audit.AuditExecutionContext;
import com.baobab.core.security.TenantContext;
import com.baobab.core.security.TenantExecution;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.Set;
import java.util.concurrent.Executors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class BaobabExecutionTest {
    private static final TenantExecution ANA = new TenantExecution("north", "ana", Set.of(), false);
    private static final TenantExecution BEN = new TenantExecution("south", "ben", Set.of(), false);

    @AfterEach void clear() { TenantContext.clear(); }

    @Test void aScopeEndsWithItsWorkEvenWhenItFails() {
        TenantContext.runAs(ANA, () -> {
            assertThatThrownBy(() -> TenantContext.runAs(BEN, () -> { throw new IllegalStateException("stop"); })).hasMessage("stop");
            assertThat(TenantContext.requireTenantId()).isEqualTo("north");
        });
        assertThat(TenantContext.current()).isEmpty();
    }

    @Test void aScopeComesBeforeWhatATestSetOnTheThread() {
        TenantContext.setCurrent(ANA);
        assertThat(TenantContext.callAs(BEN, TenantContext::requireTenantId)).isEqualTo("south");
        assertThat(TenantContext.requireTenantId()).isEqualTo("north");
    }

    @Test void anotherThreadSeesTheContextOnlyWhenItIsCarriedOver() throws Exception {
        var audit = AuditExecutionContext.create("request-1", "GET", "/api/x", null, null);
        BaobabExecution scope = BaobabExecution.current().withTenant(ANA).withAudit(audit).withConversation("chat-1");
        try (var threads = Executors.newVirtualThreadPerTaskExecutor()) {
            scope.call(() -> {
                assertThat(BaobabAiExecution.isActive()).isTrue();
                assertThat(threads.submit(() -> TenantContext.current().isEmpty()).get()).isTrue();
                BaobabExecution carried = BaobabExecution.capture();
                AuditExecutionContext.action("later", null);
                return threads.submit(() -> carried.run(() -> {
                    assertThat(TenantContext.requireTenantId()).isEqualTo("north");
                    assertThat(AuditExecutionContext.requireCurrent().requestId).isEqualTo(audit.requestId);
                    assertThat(AuditExecutionContext.requireCurrent().action).isNull();
                    assertThat(BaobabAiExecution.isActive()).isFalse();
                })).get();
            });
        }
    }
}
