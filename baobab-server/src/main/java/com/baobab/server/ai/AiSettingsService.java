package com.baobab.server.ai;

import com.baobab.core.audit.AuditCategory;
import com.baobab.core.audit.AuditEventRequest;
import com.baobab.core.audit.AuditOutcome;
import com.baobab.core.audit.AuditRecorder;
import com.baobab.core.ai.BaobabAiProvider;
import com.baobab.core.document.AiSettings;
import com.baobab.core.exception.BaobabValidationException;
import com.baobab.core.metadata.BResourceRegistry;
import com.baobab.core.persistence.BaobabDB;
import com.baobab.core.security.BaobabSecrets;
import com.baobab.core.security.TenantContext;
import com.baobab.core.service.DocumentService;
import com.baobab.core.utils.BaobabConstants;
import org.springframework.stereotype.Service;

import java.util.*;

/**
 * One AI Settings record per workspace, always named {@value #NAME}, edited by administrators in Desk. The API key
 * is a Secret field: Desk and the REST API never return it, and only {@link #resolve} reveals it, for providers.
 */
@Service
public class AiSettingsService extends DocumentService<AiSettings> {
    public static final String NAME = BaobabConstants.Resources.AI_SETTINGS;
    static final int DEFAULT_MAX_TOOL_CALLS = 12;
    static final int MAX_ORGANIZATION_INSTRUCTIONS = 4_000;

    private final BaobabSecrets secrets;
    private final BaobabAiProperties site;
    private final List<BaobabAiProvider> providers;
    private final AuditRecorder audit;

    public AiSettingsService(BaobabDB db, BResourceRegistry registry, BaobabSecrets secrets, BaobabAiProperties site,
                             List<BaobabAiProvider> providers, AuditRecorder audit) {
        super(db, registry, AiSettings.class);
        this.audit = audit;
        this.secrets = secrets;
        this.site = site;
        this.providers = providers;
    }

    @Override
    protected void validate(AiSettings settings) {
        String provider = trimmed(settings.getProvider());
        if (provider != null && providers.stream().noneMatch(p -> p.id().equals(provider))) {
            throw new BaobabValidationException("Provider must be one of: "
                    + String.join(", ", providers.stream().map(BaobabAiProvider::id).sorted().toList()) + ".");
        }
        settings.setProvider(provider);
        settings.setModel(trimmed(settings.getModel()));
        String baseUrl = trimmed(settings.getBaseUrl());
        if (baseUrl != null && !baseUrl.matches("(?i)https?://[^\\s\"'<>]+")) {
            throw new BaobabValidationException("Base URL must start with https:// or http://.");
        }
        settings.setBaseUrl(baseUrl);
        // A stored API key goes only where it was entered for: a new address or provider needs it entered again.
        if (settings.getName() != null) getDocument(NAME, settings.getName()).ifPresent(stored -> {
            boolean kept = stored.getApiKey() != null && !stored.getApiKey().isBlank()
                    && java.util.Objects.equals(stored.getApiKey(), settings.getApiKey());
            boolean moved = !java.util.Objects.equals(trimmed(stored.getBaseUrl()), baseUrl)
                    || !java.util.Objects.equals(trimmed(stored.getProvider()), provider);
            if (kept && moved) throw new BaobabValidationException(
                    "Enter the API key again when you change the provider or base URL, so a stored key never goes to a new server.");
        });
        // "default" (or empty) sends no effort, so models without effort or reasoning control accept the request.
        String effort = trimmed(settings.getEffort());
        if (effort != null && !Set.of("default", "low", "medium", "high").contains(effort)) {
            throw new BaobabValidationException("Effort must be default, low, medium or high.");
        }
        settings.setEffort(effort);
        notNegative(settings.getMaxToolCalls(), "Tool Calls per Answer");
        notNegative(settings.getUserDailyTokens(), "Tokens per User per Day");
        notNegative(settings.getTenantMonthlyTokens(), "Tokens per Workspace per Month");
        hiddenFields(settings.getHiddenFields());
        organizationInstructions(settings);
    }

    /**
     * Organization Instructions reach every chat, so they are limited, refused when they try to override the
     * assistant's rules, and every change leaves a SECURITY audit event besides the record's Version history.
     */
    private void organizationInstructions(AiSettings settings) {
        String text = trimmed(settings.getOrganizationInstructions());
        settings.setOrganizationInstructions(text);
        if (text != null && text.length() > MAX_ORGANIZATION_INSTRUCTIONS) {
            throw new BaobabValidationException("Organization Instructions can be at most 4,000 characters.");
        }
        String override = AiGuard.suspicious(text);
        if (override != null) {
            throw new BaobabValidationException("Organization Instructions cannot change the assistant's rules (\""
                    + AiGuard.excerpt(override) + "\"). Describe what to consider instead.");
        }
        String before = isNew(settings) ? null : getDocument(BaobabConstants.Resources.AI_SETTINGS, NAME)
                .map(AiSettings::getOrganizationInstructions).map(AiSettingsService::trimmed).orElse(null);
        if (!Objects.equals(before, text)) {
            Map<String, Object> details = new LinkedHashMap<>();
            details.put("before_length", before == null ? 0 : before.length());
            details.put("after_length", text == null ? 0 : text.length());
            details.put("excerpt", text == null ? "" : AiGuard.excerpt(text));
            audit.record(AuditEventRequest.builder().action("ai.organization_instructions_changed").category(AuditCategory.SECURITY)
                    .outcome(AuditOutcome.COMPLETED).referenceType(BaobabConstants.Resources.AI_SETTINGS).referenceId(NAME)
                    .source("assistant").details(details).build());
        }
    }

    /** The settings for {@code workspace}, with the site's switch and overrides applied. */
    public AiConfig resolve(String workspace) {
        AiSettings stored = TenantContext.callAs(TenantContext.system(workspace),
                () -> getDocument(BaobabConstants.Resources.AI_SETTINGS, NAME)).orElse(null);
        AiSettings settings = stored == null ? new AiSettings() : stored;
        String key = present(site.getApiKey());
        boolean keyFromServer = key != null;
        if (key == null && stored != null && stored.getApiKey() != null && !stored.getApiKey().isBlank()) {
            key = TenantContext.callAs(TenantContext.system(workspace), () -> secrets.reveal(stored, "api_key"));
        }
        return new AiConfig(
                site.isEnabled() && Boolean.TRUE.equals(settings.getEnabled()),
                first(site.getProvider(), settings.getProvider(), "anthropic"),
                first(site.getModel(), settings.getModel(), null),
                first(site.getBaseUrl(), settings.getBaseUrl(), null),
                key, keyFromServer,
                "default".equals(trimmed(settings.getEffort())) ? null : trimmed(settings.getEffort()),
                settings.getMaxToolCalls() == null || settings.getMaxToolCalls() <= 0 ? DEFAULT_MAX_TOOL_CALLS : settings.getMaxToolCalls(),
                settings.getUserDailyTokens() == null ? 500_000 : settings.getUserDailyTokens(),
                settings.getTenantMonthlyTokens() == null ? 0 : settings.getTenantMonthlyTokens(),
                hiddenFields(settings.getHiddenFields()),
                trimmed(settings.getOrganizationInstructions()));
    }

    /** Fields the assistant must never see in {@code workspace}, without revealing the key. */
    public Map<String, Set<String>> hiddenFieldsOf(String workspace) {
        return TenantContext.callAs(TenantContext.system(workspace),
                () -> getDocument(BaobabConstants.Resources.AI_SETTINGS, NAME))
                .map(settings -> hiddenFields(settings.getHiddenFields())).orElseGet(HashMap::new);
    }

    /** Parses {@code Document.field} lines. */
    static Map<String, Set<String>> hiddenFields(String text) {
        Map<String, Set<String>> hidden = new HashMap<>();
        if (text == null) return hidden;
        for (String line : text.split("[\\r\\n,]+")) {
            String entry = line.trim();
            if (entry.isEmpty()) continue;
            int dot = entry.lastIndexOf('.');
            if (dot <= 0 || dot == entry.length() - 1) {
                throw new BaobabValidationException("Hidden Fields: write each as Document.field, e.g. Employee.salary (\"" + entry + "\").");
            }
            hidden.computeIfAbsent(entry.substring(0, dot), ignored -> new HashSet<>()).add(entry.substring(dot + 1));
        }
        return hidden;
    }

    private static void notNegative(Integer value, String label) {
        if (value != null && value < 0) throw new BaobabValidationException(label + " cannot be negative.");
    }

    private static String trimmed(String value) { return value == null || value.isBlank() ? null : value.trim(); }

    private static String present(String value) { return value == null || value.isBlank() ? null : value.trim(); }

    private static String first(String a, String b, String fallback) {
        if (present(a) != null) return a.trim();
        if (present(b) != null) return b.trim();
        return fallback;
    }
}
