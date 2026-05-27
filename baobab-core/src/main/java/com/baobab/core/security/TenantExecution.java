package com.baobab.core.security;

import java.util.Set;

public record TenantExecution(String tenantId, String userId, Set<String> roles, boolean systemMode) {

    public TenantExecution {
        if (!systemMode && (tenantId == null || tenantId.isBlank())) {
            throw new IllegalArgumentException("tenantId must not be blank outside system mode");
        }
        roles = roles == null ? Set.of() : Set.copyOf(roles);
    }
}

