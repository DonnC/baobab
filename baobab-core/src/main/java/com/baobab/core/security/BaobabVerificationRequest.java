package com.baobab.core.security;

import java.util.Map;

/** Provider-defined method/purpose and opaque flow ID; answers must never be logged or queued. */
public record BaobabVerificationRequest(String tenantId, String username, String purpose, String method,
                                       String flowId, Map<String, String> answers) {
    public BaobabVerificationRequest { answers = answers == null ? Map.of() : Map.copyOf(answers); }
    @Override public String toString() { return "BaobabVerificationRequest[REDACTED]"; }
}
