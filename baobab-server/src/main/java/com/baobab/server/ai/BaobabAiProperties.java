package com.baobab.server.ai;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Site-wide assistant settings ({@code baobab.ai.*}). Workspaces configure the assistant in AI Settings; these
 * properties are the site's switch and its overrides for deployments that keep secrets outside the database.
 *
 * <ul>
 *   <li>{@code baobab.ai.enabled=false} turns the assistant off everywhere, whatever workspaces set.</li>
 *   <li>{@code baobab.ai.api-key} (or env {@code BAOBAB_AI_API_KEY}) replaces every workspace's stored key.</li>
 *   <li>{@code provider}, {@code model} and {@code base-url}, when set, replace the workspace values too.</li>
 * </ul>
 */
@Getter
@Setter
@ConfigurationProperties(prefix = "baobab.ai")
public class BaobabAiProperties {
    private boolean enabled = true;
    private String apiKey;
    private String provider;
    private String model;
    private String baseUrl;
    /** Upper bound for one reply. */
    private int maxOutputTokens = 16000;
    /** Requests that may run at once across the site; more wait in a short queue, then are refused. */
    private int concurrentRequests = 16;
    /**
     * Workspace folder the source tools read in developer mode. Empty means the folder the server was started from,
     * or its parent when that holds {@code .agents/skills}.
     */
    private String sourceRoot;
    private final Mcp mcp = new Mcp();

    /** What AI clients outside Baobab may do at {@code /mcp}, when {@code spring.ai.mcp.server.enabled} is true. */
    @Getter
    @Setter
    public static class Mcp {
        /**
         * Offers the tools that change data and run SQL too. Baobab cannot ask the user there, so the client has to;
         * off unless a deployment trusts its clients to.
         */
        private boolean allowChanges;
    }

    @Override
    public String toString() {
        return "BaobabAiProperties[enabled=" + enabled + ", provider=" + provider + ", model=" + model
                + ", apiKey=" + (apiKey == null || apiKey.isBlank() ? "none" : "set") + "]";
    }
}
