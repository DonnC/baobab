package com.baobab.core.service;

import com.baobab.core.controller.BaobabDocumentController;
import com.baobab.core.controller.ControllerRegistry;
import com.baobab.core.document.Document;
import com.baobab.core.domain.BaseBResource;
import com.baobab.core.hooks.HookContext;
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
 * Shared lifecycle entry point for generic document operations.
 */
@RequiredArgsConstructor
public class BaseDocumentService {

    private final BResourceRegistry documentDefinitionRegistry;
    private final BaobabListQueryPlanner listQueryPlanner;
    private final BaobabDB baobabDB;
    private final NamingService namingService;
    private final HookManager hookManager;
    private final ControllerRegistry controllerRegistry;
    private final Clock clock;

    @Transactional(readOnly = true)
    public List<BaseBResource> getList(String documentType, Map<String, String> requestFilters, int limit, int offset) {
        BResourceDefinition definition = documentDefinitionRegistry.getRequired(documentType);
        return baobabDB.getList(definition, toFilterCriteria(definition, requestFilters), limit, offset);
    }

    @Transactional(readOnly = true)
    public BaseBResource getDocument(String documentType, String name) {
        BResourceDefinition definition = documentDefinitionRegistry.getRequired(documentType);
        return baobabDB.getDocument(definition, name)
                .orElseThrow(() -> new NoSuchElementException("Document not found: " + documentType + "/" + name));
    }

    @Transactional
    public BaseBResource create(String documentType, String owner, Map<String, Object> values) {
        DocumentCreatePlan plan = prepareCreate(documentType, owner, values);
        BaseBResource document = (BaseBResource) plan.document();

        HookContext hookContext = HookContext.fromTenantContext(Map.of(
                "documentType", documentType,
                "operation", "create"));

        BaobabDocumentController<BaseBResource> controller = controllerRegistry.getController(documentType);

        // Lifecycle: beforeValidate
        hookManager.execute(documentType, HookEvent.BEFORE_VALIDATE, document, hookContext);
        if (controller != null) {
            controller.validate(document);
        }
        validateRequiredFields(documentDefinitionRegistry.getRequired(documentType), document.getAdditionalData());

        // Lifecycle: beforeSave
        hookManager.execute(documentType, HookEvent.BEFORE_SAVE, document, hookContext);
        if (controller != null) {
            controller.beforeSave(document);
        }

        // Persistence
        BaseBResource saved = baobabDB.save(documentDefinitionRegistry.getRequired(documentType), document);

        // Lifecycle: afterSave
        hookManager.execute(documentType, HookEvent.AFTER_SAVE, saved, hookContext);
        if (controller != null) {
            controller.afterSave(saved);
        }

        return saved;
    }

    public ListQueryPlan planList(String documentType, Map<String, String> requestFilters, int limit, int offset) {
        BResourceDefinition definition = documentDefinitionRegistry.getRequired(documentType);
        List<FilterCriterion> filters = toFilterCriteria(definition, requestFilters);
        return baobabDB.planList(definition, filters, limit, offset, TenantContext.requireTenantId());
    }

    public DocumentCreatePlan prepareCreate(String documentType, String owner, Map<String, Object> values) {
        BResourceDefinition definition = documentDefinitionRegistry.getRequired(documentType);
        Map<String, Object> effectiveValues = applyMetadataDefaults(definition, values);
        validateRequiredFields(definition, effectiveValues);

        BaseBResource document = new BaseBResource();
        Instant now = Instant.now(clock);
        document.setId(UUID.randomUUID());
        document.setName(namingService.nextName(definition, TenantContext.requireTenantId()));
        document.setTenantId(TenantContext.requireTenantId());
        document.setOwner(owner);
        document.setCreatedAt(now);
        document.setModifiedAt(now);
        document.setDocstatus(0);
        document.setVersion(0L);
        document.setAdditionalData(effectiveValues);

        return new DocumentCreatePlan(document, baobabDB.prepareInsert(definition, document));
    }

    private List<FilterCriterion> toFilterCriteria(BResourceDefinition definition, Map<String, String> requestFilters) {
        List<FilterCriterion> filters = new ArrayList<>();
        for (Map.Entry<String, String> entry : requestFilters.entrySet()) {
            BFieldDefinition field = definition.getRequiredField(entry.getKey());
            filters.add(new FilterCriterion(field.fieldname(), SqlFilterOperator.EQ, entry.getValue()));
        }
        return filters;
    }

    private Map<String, Object> applyMetadataDefaults(BResourceDefinition definition, Map<String, Object> values) {
        Map<String, Object> effectiveValues = new LinkedHashMap<>(values);
        for (BFieldDefinition field : definition.fields()) {
            if (field.defaultValue() != null) {
                effectiveValues.putIfAbsent(field.fieldname(), field.defaultValue());
            }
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
