package com.baobab.server.workflow;

import com.baobab.core.security.TenantContext;
import java.util.concurrent.ConcurrentHashMap;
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

    /** Attempts that failed, per step and marker; a step is tried on at most {@link #ATTEMPTS} runs, then left. */
    private final Map<String, Integer> failures = new ConcurrentHashMap<>();
    static final int ATTEMPTS = 3;

    /**
     * Claims the step in its own short transaction, then does the work in another, which locks the request before the
     * step as an action does. A failure releases the claim so the next run tries again, up to {@link #ATTEMPTS} runs;
     * after that the step stays claimed and is logged, so one broken step cannot hold back everyone else's reminders.
     * 1 if the work was done, 0 otherwise.
     */
    private int claimed(Map<String, Object> row, String marker, Runnable work) {
        Boolean mine = transaction.execute(status -> store.claim(row.get("id"), marker));
        if (!Boolean.TRUE.equals(mine)) return 0;
        String attempt = row.get("id") + ":" + marker;
        try {
            work.run();
            failures.remove(attempt);
            return 1;
        } catch (RuntimeException failure) {
            int tries = failures.merge(attempt, 1, Integer::sum);
            if (tries < ATTEMPTS && failures.size() < 10_000) {
                transaction.executeWithoutResult(status -> store.release(row.get("id"), marker));
                log.warn("Workflow timer for step {} failed (attempt {} of {}): {}", row.get("name"), tries, ATTEMPTS, failure.getMessage());
            } else {
                failures.remove(attempt);
                log.error("Workflow timer for step {} failed {} times and is left for a person to look at", row.get("name"), tries, failure);
            }
            return 0;
        }
    }
}
