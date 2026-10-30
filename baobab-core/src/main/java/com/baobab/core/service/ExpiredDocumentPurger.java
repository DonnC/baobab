package com.baobab.core.service;

import com.baobab.core.document.BaobabDocument;
import com.baobab.core.metadata.BResourceDefinition;
import com.baobab.core.metadata.BResourceRegistry;
import com.baobab.core.persistence.BaobabDB;
import com.baobab.core.persistence.FilterCriterion;
import com.baobab.core.persistence.RawSqlMode;
import com.baobab.core.registry.DocumentServiceRegistry;
import com.baobab.core.security.TenantContext;
import com.baobab.core.utils.BaobabConstants;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;

/**
 * Deletes matching documents of every tenant through their document service, for retention jobs.
 * Rows are found in batches across tenants, then each is deleted inside its own tenant so hooks,
 * caches and child rows are handled as for any delete.
 */
@Component
public class ExpiredDocumentPurger {

    static final int BATCH_SIZE = 500;

    private final BaobabDB baobabDB;
    private final BResourceRegistry resourceRegistry;
    private final DocumentServiceRegistry serviceRegistry;

    public ExpiredDocumentPurger(
            BaobabDB baobabDB,
            BResourceRegistry resourceRegistry,
            DocumentServiceRegistry serviceRegistry) {
        this.baobabDB = baobabDB;
        this.resourceRegistry = resourceRegistry;
        this.serviceRegistry = serviceRegistry;
    }

    /** Returns how many documents were deleted. */
    @SuppressWarnings({"unchecked", "rawtypes"})
    public int purge(String documentType, List<FilterCriterion> filters) {
        BResourceDefinition definition = resourceRegistry.getRequired(documentType);
        DocumentService service = serviceRegistry.getServiceByName(documentType)
                .orElseThrow(() -> new IllegalStateException("No document service for " + documentType));
        int purged = 0;
        while (true) {
            List<Map<String, Object>> batch = baobabDB.getRawList(definition, filters, BATCH_SIZE, 0, RawSqlMode.PRIVILEGED);
            int deleted = 0;
            for (Map<String, Object> row : batch) {
                Object tenantId = row.get(BaobabConstants.FIELD_TENANT_ID);
                String name = String.valueOf(row.get(BaobabConstants.FIELD_NAME));
                boolean removed = TenantContext.callAs(TenantContext.system(tenantId == null ? null : tenantId.toString()), () -> {
                    var document = service.getDocument(documentType, name);
                    document.ifPresent(found -> service.delete((BaobabDocument) found));
                    return document.isPresent();
                });
                if (removed) {
                    deleted++;
                }
            }
            purged += deleted;
            // A short or unproductive batch means nothing more can be removed this round.
            if (batch.size() < BATCH_SIZE || deleted == 0) {
                return purged;
            }
        }
    }
}
