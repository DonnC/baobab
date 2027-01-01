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
import com.baobab.core.metadata.BResourceDefinition;
import com.baobab.core.metadata.BResourceRegistry;
import com.baobab.core.service.GenericDocumentService;
import com.baobab.core.workflow.WorkflowDefinition;
import java.math.BigDecimal;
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
    /** What to do about a locked field: a return when this step has one, otherwise who to ask. */
    private static String lockedAdvice(WorkflowDefinition definition, WorkflowDefinition.State state) {
        if (state.isFinal()) return ".";
        boolean canReturn = definition.actions(state.name()).stream().anyMatch(action -> definition.moves(state.name(), action).stream()
                .anyMatch(move -> definition.decision(move, state.name()) == WorkflowDefinition.Decision.RETURN));
        return canReturn ? ". Ask a reviewer to return it for corrections."
                : ". This step has no way to send it back, so ask whoever runs your workflows to change it.";
    }

    // The final document fields (amended_from, cancel_reason) change only through submit, cancel and amend, whose own rules
    // keep ordinary saves from touching them, so a workflow's locked fields never stop a cancel.
    private static final Set<String> SYSTEM_FIELDS = Set.of("name", "owner", "created_by", "modified_by", "created_at", "modified_at",
            "docstatus", "version", "id", "tenant_id", "additional_data", "idx",
            BResourceDefinition.AMENDED_FROM, BResourceDefinition.CANCEL_REASON);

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
        hooks.registerSystemHook(HookEvent.AFTER_DELETE, this::afterDelete);
    }

    private void beforeSave(Document document, HookContext context) {
        if (!(document instanceof BaobabDocument record)) return;
        String type = context.documentType();
        if (type == null || WorkflowEngine.writing(type, record) || !catalog.involves(type)) return;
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
        if (instance.isEmpty()) {
            notStarted(type, record, old);
            return;
        }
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
                        + state.name() + lockedAdvice(definition, state));
            if (!state.makerState()) {
                // A field a review state opens is for that step's reviewers, not for the maker or anyone else who may write.
                if (reviewer == null) reviewer = reviewer(instance.get(), definition, old);
                if (!reviewer)
                    throw new BaobabWorkflowException(BaobabWorkflowException.Reason.FIELD_LOCKED, label(field) + " can change at "
                            + state.name() + " only by the people reviewing it.");
            }
        }
    }

    /**
     * A record of a governed document that is not in its workflow: one that did not match "applies when" or existed
     * before the workflow. Once an edit makes it match, it starts the workflow at the first step, as a new record
     * would. Until then nobody sets its state by hand.
     */
    private void notStarted(String type, BaobabDocument record, BaobabDocument old) {
        Optional<WorkflowCatalog.Published> published = catalog.forDocument(type);
        if (published.isEmpty()) return;
        String field = published.get().definition().stateField();
        Map<String, BFieldDefinition> fields = registry.getRequired(type).fieldMap();
        if (!fields.containsKey(field)) return;
        Optional<String> first = engine.firstState(type, record);
        if (first.isPresent()) {
            documents.applyInput(type, record, Map.of(field, first.get()));
            return;
        }
        if (!same(record.fieldValue(field), old.fieldValue(field), fields.get(field).fieldtype()))
            throw new BaobabWorkflowException(BaobabWorkflowException.Reason.FIELD_LOCKED, "The workflow state changes only through its actions.");
    }

    private boolean reviewer(WorkflowInstance instance, WorkflowDefinition definition, BaobabDocument record) {
        if (steps.me().isEmpty()) return true;
        String part = steps.situation(instance, definition, record).myPart();
        return "approver".equals(part) || "decided".equals(part);
    }

    private void afterSave(Document document, HookContext context) {
        if (!(document instanceof BaobabDocument record)) return;
        String type = context.documentType();
        if (type == null || !catalog.governs(type) || WorkflowEngine.writing(type, record)) return;
        // A new record, or an edited one that now matches "applies when"; start does nothing for one already in it.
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

    /** A deleted draft takes its workflow, steps and their approver lists with it, so nothing waits on a record that is gone. */
    private void afterDelete(Document document, HookContext context) {
        if (!(document instanceof BaobabDocument record)) return;
        String type = context.documentType();
        if (type == null || record.getId() == null || !catalog.involves(type)) return;
        store.instance(type, record.getId().toString()).ifPresent(store::deleteDraft);
    }

    private static boolean same(Object now, Object before, BFieldType type) {
        if (Objects.equals(now, before)) return true;
        String a = now == null ? "" : now.toString().trim();
        String b = before == null ? "" : before.toString().trim();
        if (a.equals(b)) return true;
        if (type == BFieldType.FLOAT || type == BFieldType.CURRENCY || type == BFieldType.INT) {
            try {
                return !a.isEmpty() && !b.isEmpty() && new BigDecimal(a).compareTo(new BigDecimal(b)) == 0;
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
