package com.baobab.core.hooks;

import com.baobab.core.security.TenantContext;
import com.baobab.core.security.TenantExecution;
import lombok.Builder;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Execution metadata passed to document hooks.
 *
 * <p>The context keeps hook signatures explicit and testable without forcing
 * document code to reach blindly into thread-local runtime state for every
 * piece of information.</p>
 */
@Builder
public record HookContext(
        String tenantId,
        String userId,
        String requestId,
        boolean systemMode,
        Map<String, Object> metadata
) {

    public HookContext {
        metadata = metadata == null ? Map.of() : Map.copyOf(new LinkedHashMap<>(metadata));
        requestId = requestId == null || requestId.isBlank() ? UUID.randomUUID().toString() : requestId;
    }

    public static HookContext fromTenantContext(Map<String, Object> metadata) {
        TenantExecution execution = TenantContext.requireCurrent();
        return HookContext.builder()
                .tenantId(execution.tenantId())
                .userId(execution.userId())
                .systemMode(execution.systemMode())
                .metadata(metadata)
                .build();
    }
}
