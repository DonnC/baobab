package com.baobab.core.security;

import com.baobab.core.context.BaobabExecution;
import com.baobab.core.utils.BaobabConstants;

import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;

public final class TenantContext {

    /** Only {@link #setCurrent}, for tests. Requests, jobs and scopes bind a {@link BaobabExecution}. */
    private static final ThreadLocal<TenantExecution> ON_THREAD = new ThreadLocal<>();

    private TenantContext() {
    }

    /**
     * Sets the workspace and user for this thread until {@link #clear}, where no request, job or scope is running.
     * For tests and setup code; anything else uses {@link #callAs}, which cannot be left behind.
     */
    public static void setCurrent(TenantExecution execution) {
        ON_THREAD.set(execution);
    }

    public static Optional<TenantExecution> current() {
        TenantExecution bound = BaobabExecution.current().tenant();
        return Optional.ofNullable(bound != null ? bound : ON_THREAD.get());
    }

    public static TenantExecution requireCurrent() {
        return current().orElseThrow(() -> new IllegalStateException("No tenant execution is active"));
    }

    public static String requireTenantId() {
        return requireCurrent().tenantId();
    }

    /** Undoes {@link #setCurrent}. */
    public static void clear() {
        ON_THREAD.remove();
    }

    /** Runs work as {@code execution}, then restores whatever execution was active before. */
    public static <T> T callAs(TenantExecution execution, Supplier<T> work) {
        return BaobabExecution.current().withTenant(execution).call(work::get);
    }

    public static void runAs(TenantExecution execution, Runnable work) {
        callAs(execution, () -> {
            work.run();
            return null;
        });
    }

    /** The framework acting on its own behalf in one tenant: scheduled work, jobs, maintenance. */
    public static TenantExecution system(String tenantId) {
        return new TenantExecution(
                tenantId == null || tenantId.isBlank() ? BaobabConstants.DEFAULT_TENANT : tenantId,
                BaobabConstants.DEFAULT_ACTOR,
                Set.of(),
                true);
    }
}

