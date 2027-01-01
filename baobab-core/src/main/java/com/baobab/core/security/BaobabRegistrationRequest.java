package com.baobab.core.security;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/** Registration carries profile extensions, never roles, grants or a trusted external identity. */
public record BaobabRegistrationRequest(String tenantId, String email, String password, String firstName,
                                        String lastName, String phone, Map<String, Object> additionalData) {
    public BaobabRegistrationRequest {
        additionalData = additionalData == null ? Map.of() : Collections.unmodifiableMap(new LinkedHashMap<>(additionalData));
    }
    @Override public String toString() { return "BaobabRegistrationRequest[REDACTED]"; }
}
