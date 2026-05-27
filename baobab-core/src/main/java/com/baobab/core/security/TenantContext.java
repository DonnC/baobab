package com.baobab.core.security;

import java.util.Optional;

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
}

