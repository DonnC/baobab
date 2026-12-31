package com.baobab.server.workflow;

import com.baobab.core.document.BaobabDocument;
import com.baobab.core.hooks.BaobabHook;
import com.baobab.core.hooks.HookContext;
import com.baobab.core.hooks.HookEvent;
import com.baobab.core.service.GenericDocumentService;
import com.baobab.core.security.TenantContext;
import com.baobab.core.utils.BaobabConstants;
import com.baobab.server.authoring.BaobabClientScriptService;
import com.baobab.server.runtime.BaobabRuntimeModeGuard;
import org.springframework.stereotype.Component;

import java.util.Objects;
import java.util.function.Supplier;

/**
 * Only approved code runs. Desk runs a Client Script's {@code approved_script}; this keeps it right:
 * <ul>
 * <li>while a Client Script workflow is published (outside builder mode), a save keeps the approved code as it was,
 *     whatever the request sent, and the workflow's approval copies the script into it;</li>
 * <li>with no such workflow, or in builder mode, every save approves the script as saved;</li>
 * <li>scripts an app ships are approved as shipped (see {@link #approving}).</li>
 * </ul>
 * A script saved before approval existed has no approved code yet; the code that was running then counts as approved,
 * so an upgrade switches nobody's scripts off.
 */
@Component
public class ClientScriptApproval {
    static final String APPROVED = "approved_script";
    private static final String SCRIPT = BaobabConstants.ClientScriptFields.SCRIPT;
    private static final ThreadLocal<Boolean> APPROVING = new ThreadLocal<>();

    private final WorkflowCatalog catalog;
    private final BaobabRuntimeModeGuard mode;
    private final GenericDocumentService documents;
    private final BaobabClientScriptService scripts;

    public ClientScriptApproval(WorkflowCatalog catalog, BaobabRuntimeModeGuard mode, GenericDocumentService documents,
                                BaobabClientScriptService scripts) {
        this.catalog = catalog;
        this.mode = mode;
        this.documents = documents;
        this.scripts = scripts;
    }

    /** Runs trusted server code whose saves approve the script as saved, such as installing an app's shipped script. */
    public static <T> T approving(Supplier<T> work) {
        Boolean before = APPROVING.get();
        APPROVING.set(Boolean.TRUE);
        try {
            return work.get();
        } finally {
            if (before == null) APPROVING.remove();
            else APPROVING.set(before);
        }
    }

    /** Whether changes wait for approval: a Client Script workflow is published and Baobab is not in builder mode. */
    boolean gated() {
        return !mode.mode().allowsAuthoringMutation() && catalog.forDocument(BaobabConstants.Resources.CLIENT_SCRIPT).isPresent();
    }

    @BaobabHook(resource = BaobabConstants.Resources.CLIENT_SCRIPT, event = HookEvent.BEFORE_SAVE)
    public void beforeSave(HookContext context) {
        BaobabDocument script = context.document();
        if (script == null) return;
        if (Boolean.TRUE.equals(APPROVING.get()) || !gated()) {
            script.getData().put(APPROVED, Objects.toString(script.getData().get(SCRIPT), ""));
            return;
        }
        BaobabDocument old = context.oldDocument();
        Object approved = old == null ? "" : old.getData().get(APPROVED);
        // Saved before approval existed: what was running then stays approved.
        if (approved == null) approved = Objects.toString(old.getData().get(SCRIPT), "");
        script.getData().put(APPROVED, approved);
    }

    @BaobabHook(resource = BaobabConstants.Resources.CLIENT_SCRIPT, event = HookEvent.WORKFLOW_TRANSITIONED)
    public void approved(HookContext context) {
        if (!"approved".equals(context.metadata().get("workflow_outcome")) || context.document() == null) return;
        String name = context.document().getName();
        String type = BaobabConstants.Resources.CLIENT_SCRIPT;
        BaobabDocument fresh = documents.getDocument(type, name).orElse(null);
        if (fresh == null) return;
        String before = WorkflowEngine.WRITING.get();
        WorkflowEngine.WRITING.set(WorkflowEngine.writingKey(type, fresh.getId()));
        try {
            approving(() -> TenantContext.callAs(TenantContext.system(TenantContext.requireTenantId()), () -> documents.save(fresh)));
        } finally {
            if (before == null) WorkflowEngine.WRITING.remove();
            else WorkflowEngine.WRITING.set(before);
        }
    }

    @BaobabHook(resource = BaobabConstants.Resources.CLIENT_SCRIPT, event = HookEvent.AFTER_SAVE)
    public void saved(HookContext context) {
        forget(context.document() != null ? context.document() : context.oldDocument());
    }

    @BaobabHook(resource = BaobabConstants.Resources.CLIENT_SCRIPT, event = HookEvent.AFTER_DELETE)
    public void deleted(HookContext context) {
        forget(context.oldDocument() != null ? context.oldDocument() : context.document());
    }

    private void forget(BaobabDocument script) {
        Object type = script == null ? null : script.fieldValue(BaobabConstants.ClientScriptFields.DOCUMENT_TYPE);
        if (type != null) scripts.forget(type.toString());
    }
}
