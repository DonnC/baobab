package com.baobab.core.security;

import java.util.Map;

/** Password is deliberately neither normalized nor printed. */
public record BaobabAuthenticationRequest(String tenantId, String username, String password, Map<String, String> factors) {
    /** {@code factors} answer a {@link BaobabSignInChallenge}, such as a one-time code; empty on a first attempt. */
    public BaobabAuthenticationRequest {
        factors = factors == null ? Map.of() : Map.copyOf(factors);
    }

    public BaobabAuthenticationRequest(String tenantId, String username, String password) {
        this(tenantId, username, password, Map.of());
    }

    @Override public String toString() {
        return "BaobabAuthenticationRequest[tenantId=" + tenantId + ", username=" + username
                + ", password=[REDACTED], factors=" + factors.keySet() + "]";
    }
}
