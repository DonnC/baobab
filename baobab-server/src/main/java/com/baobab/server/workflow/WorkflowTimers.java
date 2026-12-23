package com.baobab.server.workflow;

import com.baobab.core.security.TenantContext;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataAccessException;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.util.List;
import java.util.Map;

/**
 * Workflow deadlines. Every few minutes ({@code baobab.workflow.timer-cron}, default every 5 minutes) it finds open steps
 * whose reminder or due time has passed, by index, and handles each once: a reminder, or the overdue notice, escalation
 * and timed move. Each step is claimed with a conditional update in the same transaction as the work, so servers
 * sweeping at the same time act once, and a failure or a stopped server undoes the claim too: the next run tries again.
 * Held steps wait. At most {@link #PAGE} steps of each kind per workspace per run; the rest wait for the next run.
 */
@Component
@Slf4j
class WorkflowTimers {
    static final int PAGE = 200;

    private final WorkflowStore store;
    private final WorkflowEngine engine;
    private final TransactionTemplate transaction;

    WorkflowTimers(WorkflowStore store, WorkflowEngine engine, PlatformTransactionManager transactions) {
        this.store = store;
        this.engine = engine;
        this.transaction = new TransactionTemplate(transactions);
    }

    @Scheduled(cron = "${baobab.workflow.timer-cron:0 */5 * * * *}")
    public void sweep() {
        Instant now = Instant.now();
        List<String> tenants;
        try {
            tenants = store.tenantsWithDueSteps(now);
        } catch (DataAccessException notReady) {
            return;
        }
        for (String tenant : tenants) TenantContext.runAs(TenantContext.system(tenant), () -> run(now));
    }

    /** Handles the current workspace's due reminders and overdue steps as of {@code now}; returns how many were handled. */
    int run(Instant now) {
        int handled = 0;
        for (Map<String, Object> row : store.dueSteps("remind_at", "reminded_at", now, PAGE))
            handled += claimed(row, "reminded_at", () -> engine.remind(String.valueOf(row.get("name"))));
        for (Map<String, Object> row : store.dueSteps("due_at", "overdue_at", now, PAGE))
            handled += claimed(row, "overdue_at", () -> engine.overdue(String.valueOf(row.get("name"))));
        return handled;
    }

    /** Claims the step and does the work in one transaction; 1 if it was done, 0 if another server had it or it failed. */
    private int claimed(Map<String, Object> row, String marker, Runnable work) {
        try {
            Integer done = transaction.execute(status -> {
                if (!store.claim(row.get("id"), marker)) return 0;
                work.run();
                return 1;
            });
            return done == null ? 0 : done;
        } catch (RuntimeException failure) {
            log.warn("Workflow timer for step {} failed: {}", row.get("name"), failure.getMessage());
            return 0;
        }
    }
}
