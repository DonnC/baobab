package com.baobab.core.service;

import com.baobab.core.domain.BaseBResource;
import com.baobab.core.metadata.BFieldDefinition;
import com.baobab.core.metadata.BResourceDefinition;
import com.baobab.core.metadata.BResourceRegistry;
import com.baobab.core.naming.NamingService;
import com.baobab.core.persistence.BaobabDB;
import com.baobab.core.persistence.BaobabListQueryPlanner;
import com.baobab.core.persistence.FilterCriterion;
import com.baobab.core.persistence.ListQueryPlan;
import com.baobab.core.persistence.SqlFilterOperator;
import com.baobab.core.security.TenantContext;
import lombok.RequiredArgsConstructor;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Shared lifecycle entry point for generic resource operations.
 *
 * <p>This service stays intentionally framework-centric. It understands metadata,
 * tenant execution context, naming, and persistence planning, but it does not
 * hardcode business-specific logic. The goal is to make every resource travel
 * through the same predictable lifecycle no matter which module owns it.</p>
 */
@RequiredArgsConstructor
public abstract class BaseResourceService {

    private final BResourceRegistry resourceRegistry;
    private final BaobabListQueryPlanner listQueryPlanner;
    private final BaobabDB baobabDB;
    private final NamingService namingService;
    private final Clock clock;

    public ListQueryPlan planList(String doctype, Map<String, String> requestFilters, int limit, int offset) {
        BResourceDefinition definition = resourceRegistry.getRequired(doctype);
        List<FilterCriterion> filters = new ArrayList<>();

        for (Map.Entry<String, String> entry : requestFilters.entrySet()) {
            BFieldDefinition field = definition.getRequiredField(entry.getKey());
            filters.add(new FilterCriterion(field.fieldname(), SqlFilterOperator.EQ, entry.getValue()));
        }

        return baobabDB.planList(definition, filters, limit, offset, TenantContext.requireTenantId());
    }

    public ResourceCreatePlan prepareCreate(String doctype, String owner, Map<String, Object> values) {
        BResourceDefinition definition = resourceRegistry.getRequired(doctype);
        validateRequiredFields(definition, values);

        BaseBResource resource = new BaseBResource();
        Instant now = Instant.now(clock);
        resource.setId(UUID.randomUUID());
        resource.setName(namingService.nextName(definition, TenantContext.requireTenantId()));
        resource.setTenantId(TenantContext.requireTenantId());
        resource.setOwner(owner);
        resource.setCreatedAt(now);
        resource.setModifiedAt(now);
        resource.setDocstatus(0);
        resource.setAdditionalData(values);

        return new ResourceCreatePlan(resource, baobabDB.prepareInsert(definition, resource));
    }

    private void validateRequiredFields(BResourceDefinition definition, Map<String, Object> values) {
        for (BFieldDefinition field : definition.fields()) {
            if (!field.required()) {
                continue;
            }
            Object value = values.get(field.fieldname());
            if (value == null || (value instanceof String text && text.isBlank())) {
                throw new IllegalArgumentException("Missing required field: " + field.fieldname());
            }
        }
    }
}
