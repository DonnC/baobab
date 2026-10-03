package com.baobab.core.security;

/** Password is deliberately neither normalized nor printed. */
public record BaobabAuthenticationRequest(String tenantId, String username, String password) {
    @Override public String toString() {
        return "BaobabAuthenticationRequest[tenantId=" + tenantId + ", username=" + username + ", password=[REDACTED]]";
    }
}
