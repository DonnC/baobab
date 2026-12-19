package com.baobab.server.ai;

import com.baobab.core.ai.BaobabAiConnection;

import java.util.Map;
import java.util.Set;

/**
 * The assistant settings that apply to one workspace right now: AI Settings with the site's overrides over them.
 * Holds the revealed API key, so never log or return it.
 */
public record AiConfig(boolean enabled, String provider, String model, String baseUrl, String apiKey,
                       boolean keyFromServer, String effort, int maxToolCalls, long userDailyTokens,
                       long tenantMonthlyTokens, Map<String, Set<String>> hiddenFields,
                       String organizationInstructions) {

    public BaobabAiConnection connection() { return new BaobabAiConnection(provider, apiKey, baseUrl); }

    public boolean hidden(String documentType, String field) {
        return hiddenFields.getOrDefault(documentType, Set.of()).contains(field);
    }

    @Override
    public String toString() {
        return "AiConfig[enabled=" + enabled + ", provider=" + provider + ", model=" + model + ", apiKey="
                + (apiKey == null ? "none" : "set") + "]";
    }
}
