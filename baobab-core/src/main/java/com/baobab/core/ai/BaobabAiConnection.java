package com.baobab.core.ai;

/**
 * Where and how to reach a provider. {@code apiKey} is the revealed key: keep it in memory only, never log it.
 * {@code baseUrl} is null for a provider's default endpoint.
 */
public record BaobabAiConnection(String provider, String apiKey, String baseUrl) {
    @Override
    public String toString() {
        return "BaobabAiConnection[provider=" + provider + ", baseUrl=" + baseUrl + ", apiKey=" + (apiKey == null ? "none" : "set") + "]";
    }
}
