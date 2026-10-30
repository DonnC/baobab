package com.baobab.core.security;

import com.baobab.core.utils.BaobabConstants;

import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;

public final class TenantContext {

    private static final ThreadLocal<TenantExecution> CURRENT = new ThreadLocal<>();

    private TenantContext() {
    }

    public static void setCurrent(TenantExecution execution) {
        CURRENT.set(execution);
    }

    public static Optional<TenantExecution> current() {
        return Optional.ofNullable(CURRENT.get());
    }

    public static TenantExecution requireCurrent() {
        return current().orElseThrow(() -> new IllegalStateException("No tenant execution is active"));
    }

    public static String requireTenantId() {
        return requireCurrent().tenantId();
    }

    public static void clear() {
        CURRENT.remove();
    }

    /** Runs work as {@code execution}, then restores whatever execution was active before. */
    public static <T> T callAs(TenantExecution execution, Supplier<T> work) {
        TenantExecution previous = CURRENT.get();
        CURRENT.set(execution);
        try {
            return work.get();
        } finally {
            if (previous == null) {
                CURRENT.remove();
            } else {
                CURRENT.set(previous);
            }
        }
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

