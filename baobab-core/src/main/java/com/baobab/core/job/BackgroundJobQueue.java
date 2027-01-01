package com.baobab.core.job;

import static com.baobab.core.utils.BaobabConstants.*;
import static com.baobab.core.utils.BaobabConstants.JobFields.*;

import com.baobab.core.document.BackgroundJob;
import com.baobab.core.generator.BaobabMigrationService;
import com.baobab.core.metadata.BResourceRegistry;
import com.baobab.core.persistence.BaobabListQueryPlanner;
import com.baobab.core.security.TenantContext;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.util.*;
import java.util.function.Consumer;

/** Fair owner/tenant lanes and database execution fences for the framework's Background Jobs. */
@Component
public class BackgroundJobQueue {
    private static final String TOKEN = EXECUTION_TOKEN;
    public record Claim(String tenant, String name, String token, boolean recovered) {}
    private final JdbcTemplate jdbc;
    private final BackgroundJobService jobs;
    private final BResourceRegistry registry;
    private final BaobabListQueryPlanner planner;
    private final TransactionTemplate transactions;
    private final TransactionTemplate detached;
    private final long recoverySeconds;

    public BackgroundJobQueue(JdbcTemplate jdbc, BackgroundJobService jobs, BResourceRegistry registry,
            BaobabListQueryPlanner planner, PlatformTransactionManager manager,
            @Value("${baobab.jobs.recovery-delay-seconds:30}") long recoverySeconds) {
        this.jdbc = jdbc; this.jobs = jobs; this.registry = registry; this.planner = planner;
        this.transactions = new TransactionTemplate(manager);
        this.detached = new TransactionTemplate(manager);
        this.detached.setPropagationBehavior(TransactionDefinition.PROPAGATION_NOT_SUPPORTED);
        this.recoverySeconds = Math.max(5, recoverySeconds);
        new BaobabMigrationService(jdbc.getDataSource()).executeClasspathMigrationIfChanged("framework:job-queue",
                "com/baobab/core/job/job-queue-changelog.xml", getClass().getClassLoader());
    }

    private String table() { return planner.sqlDialect().tableName(registry.getRequired(Resources.BACKGROUND_JOB).tableName()); }

    private volatile boolean workloadSchemaReady;
    /**
     * Forgets lanes with no queued or running job, so a lane per record (such as one per bot run) doesn't pile up.
     * Returns how many were removed.
     */
    public int forgetIdleLanes() {
        ensureWorkloadSchema();
        String table = table();
        return jdbc.update("DELETE FROM baobab_job_workload_lane WHERE NOT EXISTS (SELECT 1 FROM " + table + " j WHERE "
                + "COALESCE(j.queue_name,'" + JobQueues.NORMAL + "')=baobab_job_workload_lane.queue_name AND j.tenant_id=baobab_job_workload_lane.tenant_id "
                + "AND COALESCE(j.lane,j.owner,'baobab')=baobab_job_workload_lane.actor AND j.status IN ('" + JOB_STATUS_QUEUED + "','" + JOB_STATUS_RUNNING + "'))");
    }

    private synchronized void ensureWorkloadSchema() {
        if (workloadSchemaReady) return;
        new BaobabMigrationService(jdbc.getDataSource()).executeClasspathMigrationIfChanged("framework:job-workloads",
                "com/baobab/core/job/job-workloads-changelog.xml", getClass().getClassLoader());
        new BaobabMigrationService(jdbc.getDataSource()).executeClasspathMigrationIfChanged("framework:job-labels",
                "com/baobab/core/job/job-labels-changelog.xml", getClass().getClassLoader());
        workloadSchemaReady = true;
    }

    private volatile boolean waitingIndexReady;
    /**
     * An idle server asks "is anything waiting?" often; this index holds only waiting and running jobs, so the answer
     * reads a page or two however long the job history grows. Tried at each check until it is there and valid.
     */
    private void ensureWaitingIndex() {
        if (waitingIndexReady) return;
        waitingIndexReady = new BaobabMigrationService(jdbc.getDataSource()).ensureIndex("idx_job_waiting",
                "CREATE INDEX CONCURRENTLY IF NOT EXISTS idx_job_waiting ON " + table()
                        + " (queue_name) WHERE status IN ('" + JOB_STATUS_QUEUED + "','" + JOB_STATUS_RUNNING + "')");
    }
    public Claim next() { return next(JobWorkload.NORMAL); }

    /**
     * Whether any job is waiting or running in any queue: one indexed query, so an idle server checks cheaply before
     * looking queue by queue. A table not created yet counts as nothing waiting.
     */
    public boolean anyWaiting() {
        try {
            ensureWorkloadSchema();
            ensureWaitingIndex();
        } catch (RuntimeException notYet) {
            // Tried again on the next check; the question below is answered either way.
        }
        try {
            return !jdbc.queryForList("SELECT 1 FROM " + table() + " WHERE status IN ('" + JOB_STATUS_QUEUED + "','" + JOB_STATUS_RUNNING
                    + "') FETCH FIRST 1 ROWS ONLY").isEmpty();
        } catch (DataAccessException notReady) {
            return false;
        }
    }
    public Claim next(JobWorkload workload) {
        return next(workload.queueName());
    }
    public Claim next(String queue) {
        JobQueues.validateName(queue);
        ensureWorkloadSchema();
        String table = table();
        try {
            jdbc.update("INSERT INTO baobab_job_workload_lane (queue_name,tenant_id,actor,last_served) "
                    + "SELECT DISTINCT ?,j.tenant_id,COALESCE(j.lane,j.owner,'baobab'),0 FROM " + table + " j "
                    + "WHERE COALESCE(j.queue_name,'" + JobQueues.NORMAL + "')=? AND j.status IN ('" + JOB_STATUS_QUEUED + "','" + JOB_STATUS_RUNNING + "') AND NOT EXISTS "
                    + "(SELECT 1 FROM baobab_job_workload_lane l WHERE l.queue_name=? AND l.tenant_id=j.tenant_id AND l.actor=COALESCE(j.lane,j.owner,'baobab'))", queue, queue, queue);
        } catch (DuplicateKeyException concurrentRegistration) { /* another worker registered the same lane */ }
        Object cutoff = planner.sqlDialect().jdbcValue(Instant.now().minusSeconds(recoverySeconds));
        var candidates = jdbc.queryForList("SELECT l.* FROM baobab_job_workload_lane l WHERE l.queue_name=? AND EXISTS (SELECT 1 FROM " + table
                + " j WHERE COALESCE(j.queue_name,'" + JobQueues.NORMAL + "')=l.queue_name AND j.tenant_id=l.tenant_id AND COALESCE(j.lane,j.owner,'baobab')=l.actor "
                + "AND ((j.status='" + JOB_STATUS_RUNNING + "' AND j.modified_at<=?) OR (j.status='" + JOB_STATUS_QUEUED + "' AND NOT EXISTS "
                + "(SELECT 1 FROM " + table + " r WHERE COALESCE(r.queue_name,'" + JobQueues.NORMAL + "')=l.queue_name AND r.tenant_id=l.tenant_id AND COALESCE(r.lane,r.owner,'baobab')=l.actor AND r.status='" + JOB_STATUS_RUNNING + "')))) "
                + "ORDER BY l.last_served,l.tenant_id,l.actor LIMIT 64", queue, cutoff);
        for (var lane : candidates) {
            String tenant = lane.get("tenant_id").toString(), actor = lane.get("actor").toString();
            Claim claim = transactions.execute(status -> {
                var locked = jdbc.queryForList("SELECT actor FROM baobab_job_workload_lane WHERE queue_name=? AND tenant_id=? AND actor=? FOR UPDATE SKIP LOCKED", queue, tenant, actor);
                if (locked.isEmpty()) return null;
                var rows = jdbc.queryForList("SELECT name,status FROM " + table + " j WHERE COALESCE(queue_name,'" + JobQueues.NORMAL + "')=? AND tenant_id=? AND COALESCE(lane,owner,'baobab')=? "
                        + "AND ((status='" + JOB_STATUS_RUNNING + "' AND modified_at<=?) OR (status='" + JOB_STATUS_QUEUED + "' AND NOT EXISTS (SELECT 1 FROM " + table
                        + " r WHERE COALESCE(r.queue_name,'" + JobQueues.NORMAL + "')=? AND r.tenant_id=? AND COALESCE(r.lane,r.owner,'baobab')=? AND r.status='" + JOB_STATUS_RUNNING + "'))) "
                        + "ORDER BY CASE WHEN status='" + JOB_STATUS_RUNNING + "' THEN 0 ELSE 1 END,modified_at,name LIMIT 1 FOR UPDATE SKIP LOCKED",
                        queue, tenant, actor, cutoff, queue, tenant, actor);
                if (rows.isEmpty()) return null;
                jdbc.update("UPDATE baobab_job_workload_lane SET last_served=? WHERE queue_name=? AND tenant_id=? AND actor=?", System.currentTimeMillis(), queue, tenant, actor);
                var row = rows.get(0);
                return TenantContext.callAs(TenantContext.system(tenant), () -> {
                    BackgroundJob job = jobs.getDocument(Resources.BACKGROUND_JOB, row.get("name").toString()).orElseThrow();
                    String token = UUID.randomUUID().toString();
                    job.setStatus(JOB_STATUS_RUNNING); job.getData().put(TOKEN, token); jobs.save(job);
                    return new Claim(tenant, job.getName(), token, JOB_STATUS_RUNNING.equals(row.get("status")));
                });
            });
            if (claim != null) return claim;
        }
        return null;
    }

    /** Keep the execution fence locked, but let job work commit its own item transactions independently. */
    public void execute(Claim claim, Consumer<BackgroundJob> work) {
        TenantContext.runAs(TenantContext.system(claim.tenant()), () -> transactions.executeWithoutResult(status -> {
            var rows = jdbc.queryForList("SELECT name FROM " + table() + " WHERE tenant_id=? AND name=? FOR UPDATE", claim.tenant(), claim.name());
            if (rows.isEmpty()) return;
            BackgroundJob job = jobs.getDocument(Resources.BACKGROUND_JOB, claim.name()).orElseThrow();
            if (!JOB_STATUS_RUNNING.equals(job.getStatus()) || !claim.token().equals(job.getData().get(TOKEN))) return;
            detached.executeWithoutResult(ignored -> work.accept(job));
            if (!JOB_STATUS_QUEUED.equals(job.getStatus())) job.getData().remove(TOKEN);
            jobs.save(job);
        }));
    }
}
