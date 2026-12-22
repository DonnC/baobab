package com.baobab.server.workflow;

import com.baobab.core.document.BaobabDocument;
import com.baobab.core.document.Document;
import com.baobab.core.document.WorkflowInstance;
import com.baobab.core.exception.BaobabWorkflowException;
import com.baobab.core.hooks.HookContext;
import com.baobab.core.hooks.HookEvent;
import com.baobab.core.hooks.HookManager;
import com.baobab.core.metadata.BFieldDefinition;
import com.baobab.core.metadata.BFieldType;
import com.baobab.core.metadata.BResourceRegistry;
import com.baobab.core.service.GenericDocumentService;
import com.baobab.core.workflow.WorkflowDefinition;
import org.springframework.stereotype.Component;

import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * Keeps saves in step with workflows. A new record gets its first state and its workflow; while a record is in review
 * or done, only the fields its state lists as editable may change, and the state field changes only through actions.
 * Deleting a record that has left draft is refused.
 */
@Component
class WorkflowGuard {
    private static final Set<String> SYSTEM_FIELDS = Set.of("name", "owner", "created_by", "modified_by", "created_at", "modified_at",
            "docstatus", "version", "id", "tenant_id", "additional_data", "idx");

    private final WorkflowCatalog catalog;
    private final WorkflowStore store;
    private final WorkflowEngine engine;
    private final BResourceRegistry registry;
    private final GenericDocumentService documents;
    private final WorkflowSteps steps;

    WorkflowGuard(WorkflowCatalog catalog, WorkflowStore store, WorkflowEngine engine, BResourceRegistry registry,
            GenericDocumentService documents, WorkflowSteps steps, HookManager hooks) {
        this.steps = steps;
        this.catalog = catalog;
        this.store = store;
        this.engine = engine;
        this.registry = registry;
        this.documents = documents;
        hooks.registerSystemHook(HookEvent.BEFORE_SAVE, this::beforeSave);
        hooks.registerSystemHook(HookEvent.AFTER_SAVE, this::afterSave);
        hooks.registerSystemHook(HookEvent.BEFORE_DELETE, this::beforeDelete);
    }

    private void beforeSave(Document document, HookContext context) {
        if (!(document instanceof BaobabDocument record)) return;
        String type = context.documentType();
        if (type == null || WorkflowEngine.WRITING.get() || !catalog.involves(type)) return;
        BaobabDocument old = context.oldDocument();
        if (old == null) {
            if (!catalog.governs(type)) return;
            engine.firstState(type, record).ifPresent(first -> {
                String field = catalog.forDocument(type).orElseThrow().definition().stateField();
                if (registry.getRequired(type).fieldMap().containsKey(field)) documents.applyInput(type, record, Map.of(field, first));
            });
            return;
        }
        Optional<WorkflowInstance> instance = old.getId() == null ? Optional.empty() : store.instance(type, old.getId().toString());
        if (instance.isEmpty()) return;
        WorkflowDefinition definition = catalog.version(instance.get().getWorkflow());
        WorkflowDefinition.State state = definition.requireState(instance.get().getState());
        Map<String, BFieldDefinition> fields = registry.getRequired(type).fieldMap();
        Boolean reviewer = null;
        for (BFieldDefinition field : fields.values()) {
            String name = field.fieldname();
            if (SYSTEM_FIELDS.contains(name) || same(record.fieldValue(name), old.fieldValue(name), field.fieldtype())) continue;
            if (name.equals(definition.stateField()))
                throw new BaobabWorkflowException(BaobabWorkflowException.Reason.FIELD_LOCKED, "The workflow state changes only through its actions.");
            if (!state.makerState() && !state.editable().contains(name))
                throw new BaobabWorkflowException(BaobabWorkflowException.Reason.FIELD_LOCKED, label(field) + " cannot change while this request is at "
                        + state.name() + (state.isFinal() ? "." : ". Ask a reviewer to return it for corrections."));
            if (!state.makerState()) {
                // A field a review state opens is for that step's reviewers, not for the maker or anyone else who may write.
                if (reviewer == null) reviewer = reviewer(instance.get(), definition, old);
                if (!reviewer)
                    throw new BaobabWorkflowException(BaobabWorkflowException.Reason.FIELD_LOCKED, label(field) + " can change at "
                            + state.name() + " only by the people reviewing it.");
            }
        }
    }

    private boolean reviewer(WorkflowInstance instance, WorkflowDefinition definition, BaobabDocument record) {
        if (steps.me().isEmpty()) return true;
        String part = steps.situation(instance, definition, record).myPart();
        return "approver".equals(part) || "decided".equals(part);
    }

    private void afterSave(Document document, HookContext context) {
        if (!(document instanceof BaobabDocument record)) return;
        String type = context.documentType();
        if (type == null || context.oldDocument() != null || !catalog.governs(type) || WorkflowEngine.WRITING.get()) return;
        engine.start(type, record);
    }

    private void beforeDelete(Document document, HookContext context) {
        if (!(document instanceof BaobabDocument record)) return;
        String type = context.documentType();
        if (type == null || record.getId() == null || !catalog.involves(type)) return;
        store.instance(type, record.getId().toString()).ifPresent(instance -> {
            if (!WorkflowDefinition.Kind.DRAFT.name().equalsIgnoreCase(instance.getStateKind()))
                throw new BaobabWorkflowException(BaobabWorkflowException.Reason.FIELD_LOCKED,
                        record.getName() + " is " + instance.getState() + " and cannot be deleted.");
        });
    }

    private static boolean same(Object now, Object before, BFieldType type) {
        if (Objects.equals(now, before)) return true;
        String a = now == null ? "" : now.toString().trim();
        String b = before == null ? "" : before.toString().trim();
        if (a.equals(b)) return true;
        if (type == BFieldType.FLOAT || type == BFieldType.CURRENCY || type == BFieldType.INT) {
            try {
                return !a.isEmpty() && !b.isEmpty() && new java.math.BigDecimal(a).compareTo(new java.math.BigDecimal(b)) == 0;
            } catch (NumberFormatException notNumbers) {
                return false;
            }
        }
        return false;
    }

    private static String label(BFieldDefinition field) {
        return field.label() == null || field.label().isBlank() ? field.fieldname() : field.label();
    }
}
