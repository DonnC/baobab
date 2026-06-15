package com.baobab.core.job;

import com.baobab.core.document.BackgroundJob;
import com.baobab.core.metadata.BResourceDefinition;
import com.baobab.core.metadata.BResourceRegistry;
import com.baobab.core.persistence.BaobabDB;
import com.baobab.core.persistence.FilterCriterion;
import com.baobab.core.persistence.RawSqlMode;
import com.baobab.core.persistence.SqlFilterOperator;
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

    public List<BackgroundJob> getQueuedJobsPrivileged(int limit) {
        BResourceDefinition definition = resourceRegistry.getRequired(BaobabConstants.Resources.BACKGROUND_JOB);
        List<Map<String, Object>> rows = baobabDB.getRawList(
                definition,
                List.of(new FilterCriterion(
                        BaobabConstants.JobFields.STATUS,
                        SqlFilterOperator.EQ,
                        BaobabConstants.JOB_STATUS_QUEUED)),
                limit,
                0,
                RawSqlMode.PRIVILEGED);
        return rows.stream()
                .map(row -> hydrateDocument(definition.resourceName(), new BackgroundJob(), row))
                .toList();
    }
}
