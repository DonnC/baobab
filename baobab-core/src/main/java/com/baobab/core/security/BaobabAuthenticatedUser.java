package com.baobab.core.security;

import java.util.Map;
import java.util.Set;
import java.util.Collections;
import java.util.LinkedHashMap;

/** Provider-neutral identity. Metadata is public application data, never credentials. */
public record BaobabAuthenticatedUser(String id, String username, String email, String displayName,
                                      String tenantId, Set<String> roles, Map<String, Object> metadata) implements java.security.Principal, java.io.Serializable {
    public BaobabAuthenticatedUser {
        if (id == null || id.isBlank() || username == null || username.isBlank()
                || tenantId == null || tenantId.isBlank()) {
            throw new IllegalArgumentException("Identity requires id, username and tenantId");
        }
        roles = roles == null ? Set.of() : Set.copyOf(roles);
        metadata = metadata == null ? Map.of() : Collections.unmodifiableMap(new LinkedHashMap<>(metadata));
        displayName = displayName == null || displayName.isBlank() ? username : displayName;
    }
    @Override @com.fasterxml.jackson.annotation.JsonIgnore
    public String getName() { return username; }
}
