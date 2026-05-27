package com.baobab.core.service;

import com.baobab.core.domain.BaseBResource;
import com.baobab.core.hooks.HookEvent;
import com.baobab.core.hooks.HookManager;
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
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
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
public class BaseResourceService {

    private final BResourceRegistry resourceRegistry;
    private final BaobabListQueryPlanner listQueryPlanner;
    private final BaobabDB baobabDB;
    private final NamingService namingService;
    private final HookManager hookManager;
    private final Clock clock;

    @Transactional(readOnly = true)
    public List<BaseBResource> getList(String doctype, Map<String, String> requestFilters, int limit, int offset) {
        BResourceDefinition definition = resourceRegistry.getRequired(doctype);
        return baobabDB.getList(definition, toFilterCriteria(definition, requestFilters), limit, offset);
    }

    @Transactional(readOnly = true)
    public BaseBResource getDoc(String doctype, String name) {
        BResourceDefinition definition = resourceRegistry.getRequired(doctype);
        return baobabDB.getDoc(definition, name)
                .orElseThrow(() -> new NoSuchElementException("Document not found: " + doctype + "/" + name));
    }

    @Transactional
    public BaseBResource create(String doctype, String owner, Map<String, Object> values) {
        ResourceCreatePlan plan = prepareCreate(doctype, owner, values);
        hookManager.execute(doctype, HookEvent.BEFORE_VALIDATE, plan.resource());
        validateRequiredFields(resourceRegistry.getRequired(doctype), plan.resource().getAdditionalData());
        hookManager.execute(doctype, HookEvent.BEFORE_SAVE, plan.resource());
        BaseBResource saved = baobabDB.save(resourceRegistry.getRequired(doctype), plan.resource());
        hookManager.execute(doctype, HookEvent.AFTER_SAVE, saved);
        return saved;
    }

    public ListQueryPlan planList(String doctype, Map<String, String> requestFilters, int limit, int offset) {
        BResourceDefinition definition = resourceRegistry.getRequired(doctype);
        List<FilterCriterion> filters = toFilterCriteria(definition, requestFilters);
        return baobabDB.planList(definition, filters, limit, offset, TenantContext.requireTenantId());
    }

    public ResourceCreatePlan prepareCreate(String doctype, String owner, Map<String, Object> values) {
        BResourceDefinition definition = resourceRegistry.getRequired(doctype);
        Map<String, Object> effectiveValues = applyDefaultValues(definition, values);
        validateRequiredFields(definition, effectiveValues);

        BaseBResource resource = new BaseBResource();
        Instant now = Instant.now(clock);
        resource.setId(UUID.randomUUID());
        resource.setName(namingService.nextName(definition, TenantContext.requireTenantId()));
        resource.setTenantId(TenantContext.requireTenantId());
        resource.setOwner(owner);
        resource.setCreatedAt(now);
        resource.setModifiedAt(now);
        resource.setDocstatus(0);
        resource.setAdditionalData(effectiveValues);

        return new ResourceCreatePlan(resource, baobabDB.prepareInsert(definition, resource));
    }

    private List<FilterCriterion> toFilterCriteria(BResourceDefinition definition, Map<String, String> requestFilters) {
        List<FilterCriterion> filters = new ArrayList<>();
        for (Map.Entry<String, String> entry : requestFilters.entrySet()) {
            BFieldDefinition field = definition.getRequiredField(entry.getKey());
            filters.add(new FilterCriterion(field.fieldname(), SqlFilterOperator.EQ, entry.getValue()));
        }
        return filters;
    }

    private Map<String, Object> applyDefaultValues(BResourceDefinition definition, Map<String, Object> values) {
        Map<String, Object> effectiveValues = new LinkedHashMap<>(values);
        // TODO: why is the Task here? dont hardcode things
        if ("Task".equals(definition.resourceName())) {
            effectiveValues.putIfAbsent("status", "Open");
            effectiveValues.putIfAbsent("priority", "Medium");
        }
        return effectiveValues;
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
