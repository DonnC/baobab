package com.baobab.core.security;

import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import java.util.Set;

@NullMarked
public record TenantExecution(@Nullable String tenantId, @Nullable String userId, Set<String> roles, boolean systemMode) {

    public TenantExecution {
        if (!systemMode && (tenantId == null || tenantId.isBlank())) {
            throw new IllegalArgumentException("tenantId must not be blank outside system mode");
        }
        roles = roles == null ? Set.of() : Set.copyOf(roles);
    }
}

