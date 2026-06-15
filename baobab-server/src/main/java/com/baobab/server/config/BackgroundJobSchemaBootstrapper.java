package com.baobab.server.config;

import com.baobab.core.document.BackgroundJob;
import com.baobab.core.job.BackgroundJobService;
import com.baobab.core.metadata.BResourceDefinition;
import com.baobab.core.metadata.BResourceRegistry;
import com.baobab.core.persistence.BaobabDB;
import com.baobab.core.persistence.RawSqlMode;
import com.baobab.core.security.TenantContext;
import com.baobab.core.security.TenantExecution;
import com.baobab.core.utils.BaobabConstants;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Component
@Order(210)
@Slf4j
public class BackgroundJobSchemaBootstrapper implements ApplicationRunner {

    private final BaobabDB baobabDB;
    private final BResourceRegistry resourceRegistry;
    private final BackgroundJobService backgroundJobService;

    public BackgroundJobSchemaBootstrapper(
            BaobabDB baobabDB,
            BResourceRegistry resourceRegistry,
            BackgroundJobService backgroundJobService) {
        this.baobabDB = baobabDB;
        this.resourceRegistry = resourceRegistry;
        this.backgroundJobService = backgroundJobService;
    }

    @Override
    public void run(ApplicationArguments args) {
        BResourceDefinition definition = resourceRegistry.getRequired(BaobabConstants.Resources.BACKGROUND_JOB);
        List<Map<String, Object>> rows = baobabDB.getRawList(definition, List.of(), 1000, 0, RawSqlMode.PRIVILEGED);
        int repaired = 0;
        for (Map<String, Object> row : rows) {
            if (!needsRepair(row)) {
                continue;
            }
            repairRow(definition, row);
            repaired++;
        }
        if (repaired > 0) {
            log.info("Reconciled {} legacy BackgroundJob row(s) into the physical queue schema", repaired);
        }
    }

    private boolean needsRepair(Map<String, Object> row) {
        Map<String, Object> additionalData = additionalData(row);
        return hasLegacyValue(row, additionalData, BaobabConstants.JobFields.STATUS)
                || hasLegacyValue(row, additionalData, BaobabConstants.JobFields.JOB_CLASS)
                || hasLegacyValue(row, additionalData, BaobabConstants.JobFields.METHOD_NAME)
                || hasLegacyValue(row, additionalData, BaobabConstants.JobFields.ARGUMENTS_JSON)
                || hasLegacyValue(row, additionalData, BaobabConstants.JobFields.PROGRESS)
                || hasLegacyValue(row, additionalData, BaobabConstants.JobFields.ERROR_LOG);
    }

    private boolean hasLegacyValue(Map<String, Object> row, Map<String, Object> additionalData, String fieldname) {
        return row.get(fieldname) == null && additionalData.containsKey(fieldname);
    }

    private void repairRow(BResourceDefinition definition, Map<String, Object> row) {
        BackgroundJob job = new BackgroundJob();
        backgroundJobService.hydrateDocument(definition.resourceName(), job, flattenRow(row));
        TenantExecution previous = TenantContext.current().orElse(null);
        String tenantId = row.get(BaobabConstants.FIELD_TENANT_ID) == null
                ? BaobabConstants.DEFAULT_TENANT
                : row.get(BaobabConstants.FIELD_TENANT_ID).toString();
        try {
            TenantContext.setCurrent(new TenantExecution(
                    tenantId,
                    BaobabConstants.DEFAULT_ACTOR,
                    java.util.Set.of(),
                    true));
            backgroundJobService.save(job);
        } finally {
            if (previous != null) {
                TenantContext.setCurrent(previous);
            } else {
                TenantContext.clear();
            }
        }
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> additionalData(Map<String, Object> row) {
        Object value = row.get(BaobabConstants.FIELD_ADDITIONAL_DATA);
        if (value instanceof Map<?, ?> mapValue) {
            Map<String, Object> normalized = new LinkedHashMap<>();
            mapValue.forEach((key, entryValue) -> normalized.put(String.valueOf(key), entryValue));
            return normalized;
        }
        return Map.of();
    }

    private Map<String, Object> flattenRow(Map<String, Object> row) {
        Map<String, Object> flattened = new LinkedHashMap<>(row);
        flattened.putAll(additionalData(row));
        return flattened;
    }
}
