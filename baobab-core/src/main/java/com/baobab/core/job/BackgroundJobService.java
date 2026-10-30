package com.baobab.core.job;

import com.baobab.core.document.BackgroundJob;
import com.baobab.core.metadata.BResourceDefinition;
import com.baobab.core.metadata.BResourceRegistry;
import com.baobab.core.persistence.BaobabDB;
import com.baobab.core.persistence.FilterCriterion;
import com.baobab.core.persistence.RawSqlMode;
import com.baobab.core.persistence.SqlFilterOperator;
import com.baobab.core.security.TenantContext;
import com.baobab.core.service.DocumentService;
import com.baobab.core.utils.BaobabConstants;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Map;

@Service
@Slf4j
public class BackgroundJobService extends DocumentService<BackgroundJob> {

    public BackgroundJobService(BaobabDB baobabDB, BResourceRegistry resourceRegistry) {
        super(baobabDB, resourceRegistry, BackgroundJob.class);
    }

    @Override
    protected boolean cachesDocuments() {
        return false;
    }

    /** Queued jobs of every tenant, oldest first. */
    public List<BackgroundJob> getQueuedJobsPrivileged(int limit) {
        return jobsWithStatus(BaobabConstants.JOB_STATUS_QUEUED, limit);
    }

    /**
     * Moves a queued job to Running in one conditional update. Returns false when another worker
     * claimed it first. Call it inside the job's tenant.
     */
    public boolean claim(BackgroundJob job) {
        boolean claimed = baobabDB.updateIf(
                definition(),
                job.getName(),
                Map.of(BaobabConstants.JobFields.STATUS, BaobabConstants.JOB_STATUS_QUEUED),
                Map.of(BaobabConstants.JobFields.STATUS, BaobabConstants.JOB_STATUS_RUNNING));
        if (claimed) {
            job.setStatus(BaobabConstants.JOB_STATUS_RUNNING);
        }
        return claimed;
    }

    /**
     * Marks jobs left Running by a stopped server as Failed, so they are visible and can be queued
     * again. Only call it where this instance is the job worker, before it polls.
     */
    public int failInterruptedJobs() {
        List<BackgroundJob> interrupted = jobsWithStatus(BaobabConstants.JOB_STATUS_RUNNING, 1000);
        for (BackgroundJob job : interrupted) {
            TenantContext.runAs(TenantContext.system(job.getTenantId()), () -> {
                job.setStatus(BaobabConstants.JOB_STATUS_FAILED);
                job.setErrorLog("Interrupted: the server stopped while this job was running. Queue it again if it is still needed.");
                save(job);
            });
        }
        return interrupted.size();
    }

    private List<BackgroundJob> jobsWithStatus(String status, int limit) {
        BResourceDefinition definition = definition();
        List<Map<String, Object>> rows = baobabDB.getRawList(
                definition,
                List.of(new FilterCriterion(BaobabConstants.JobFields.STATUS, SqlFilterOperator.EQ, status)),
                limit,
                0,
                RawSqlMode.PRIVILEGED,
                true);
        return rows.stream()
                .map(row -> hydrateDocument(definition.resourceName(), new BackgroundJob(), BaobabDB.flattenRawRow(row)))
                .toList();
    }

    private BResourceDefinition definition() {
        return resourceRegistry.getRequired(BaobabConstants.Resources.BACKGROUND_JOB);
    }
}
