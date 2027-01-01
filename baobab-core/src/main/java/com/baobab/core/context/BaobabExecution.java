package com.baobab.core.context;

import com.baobab.core.security.TenantContext;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import com.baobab.core.audit.AuditExecutionContext;
import com.baobab.core.security.BaobabSecuritySnapshot;
import com.baobab.core.security.TenantExecution;

/**
 * Who the running work belongs to: workspace, user, permissions, audit details and, when the assistant is acting, its
 * conversation. One immutable value, bound for exactly as long as the work runs, so nothing is left behind for the
 * next request or job on the same thread. Parts that are unknown are {@code null}.
 *
 * <p>Read the parts through {@code TenantContext}, {@code Baobab.user()} and the like. Use this class to carry the
 * context to another thread, which never happens by itself:</p>
 *
 * <pre>{@code
 * BaobabExecution context = BaobabExecution.capture();
 * executor.execute(() -> context.run(this::callTheBank));
 * }</pre>
 */
@NullMarked
public record BaobabExecution(@Nullable TenantExecution tenant, BaobabLocal.@Nullable Context user,
                              @Nullable BaobabSecuritySnapshot permissions,
                              AuditExecutionContext.@Nullable State audit, @Nullable String conversation) {

    private static final ScopedValue<BaobabExecution> CURRENT = ScopedValue.newInstance();
    private static final BaobabExecution NONE = new BaobabExecution(null, null, null, null, null);

    /** The context of the running work; every part is {@code null} outside a request, job or scope. */
    public static BaobabExecution current() {
        return CURRENT.orElse(NONE);
    }

    /**
     * The current context, safe to hand to another thread: audit details are copied, and the assistant's mark stays
     * behind because only its own tools act for it.
     */
    public static BaobabExecution capture() {
        BaobabExecution now = current();
        return new BaobabExecution(TenantContext.current().orElse(null), now.user, now.permissions,
                now.audit == null ? null : AuditExecutionContext.snapshot(), null);
    }

    public BaobabExecution withTenant(@Nullable TenantExecution value) {
        return new BaobabExecution(value, user, permissions, audit, conversation);
    }

    public BaobabExecution withUser(BaobabLocal.@Nullable Context value) {
        return new BaobabExecution(tenant, value, permissions, audit, conversation);
    }

    public BaobabExecution withPermissions(@Nullable BaobabSecuritySnapshot value) {
        return new BaobabExecution(tenant, user, value, audit, conversation);
    }

    public BaobabExecution withAudit(AuditExecutionContext.@Nullable State value) {
        return new BaobabExecution(tenant, user, permissions, value, conversation);
    }

    public BaobabExecution withConversation(@Nullable String value) {
        return new BaobabExecution(tenant, user, permissions, audit, value);
    }

    /** Runs {@code work} in this context; whatever was current before is current again afterwards. */
    public <T, X extends Throwable> T call(ScopedValue.CallableOp<? extends T, X> work) throws X {
        return ScopedValue.where(CURRENT, this).call(work);
    }

    /** As {@link #call}, for work without a result. */
    public void run(Runnable work) {
        ScopedValue.where(CURRENT, this).run(work);
    }
}
