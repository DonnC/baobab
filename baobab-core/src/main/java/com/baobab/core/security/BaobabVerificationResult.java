package com.baobab.core.security;

import java.time.Instant;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/** Only browser-safe challenge details. The provider owns single use, expiry and attempt enforcement. */
public record BaobabVerificationResult(boolean verified, String flowId, Instant expiresAt, Map<String, Object> details) {
    public BaobabVerificationResult { details = details == null ? Map.of() : Collections.unmodifiableMap(new LinkedHashMap<>(details)); }
}
