package com.baobab.server.workflow;

import com.baobab.core.security.TenantContext;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataAccessException;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.List;
import java.util.Map;

/**
 * Workflow deadlines. Every few minutes ({@code baobab.workflow.timer-cron}, default every 5 minutes) it finds open steps
 * whose reminder or due time has passed, by index, and handles each once: a reminder, or the overdue notice, escalation
 * and timed move. Each step is claimed with a conditional update, so servers sweeping at the same time act once. Held
 * steps wait. At most {@link #PAGE} steps of each kind per workspace per run; the rest wait for the next run.
 */
@Component
@Slf4j
class WorkflowTimers {
    static final int PAGE = 200;

    private final WorkflowStore store;
    private final WorkflowEngine engine;

    WorkflowTimers(WorkflowStore store, WorkflowEngine engine) {
        this.store = store;
        this.engine = engine;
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
        for (Map<String, Object> row : store.dueSteps("remind_at", "reminded_at", now, PAGE)) {
            if (!store.claim(row.get("id"), "reminded_at")) continue;
            handled += safely(() -> engine.remind(String.valueOf(row.get("name"))), row);
        }
        for (Map<String, Object> row : store.dueSteps("due_at", "overdue_at", now, PAGE)) {
            if (!store.claim(row.get("id"), "overdue_at")) continue;
            handled += safely(() -> engine.overdue(String.valueOf(row.get("name"))), row);
        }
        return handled;
    }

    private static int safely(Runnable work, Map<String, Object> row) {
        try {
            work.run();
            return 1;
        } catch (RuntimeException failure) {
            log.warn("Workflow timer for step {} failed: {}", row.get("name"), failure.getMessage());
            return 0;
        }
    }
}
