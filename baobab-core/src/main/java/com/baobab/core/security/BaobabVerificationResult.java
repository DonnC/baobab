package com.baobab.core.security;

import java.time.Instant;
import java.util.Map;

/** Only browser-safe challenge details. The provider owns single use, expiry and attempt enforcement. */
public record BaobabVerificationResult(boolean verified, String flowId, Instant expiresAt, Map<String, Object> details) {
    public BaobabVerificationResult { details = details == null ? Map.of() : java.util.Collections.unmodifiableMap(new java.util.LinkedHashMap<>(details)); }
}
