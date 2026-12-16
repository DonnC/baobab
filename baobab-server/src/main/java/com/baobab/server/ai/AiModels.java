package com.baobab.server.ai;

import com.baobab.core.ai.BaobabAiConnection;
import com.baobab.core.ai.BaobabAiModelOptions;
import com.baobab.core.ai.BaobabAiProvider;
import com.baobab.core.exception.BaobabAiException;
import com.baobab.core.security.TenantContext;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.stereotype.Component;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/** The model each workspace chose in AI Settings, built once and reused while its settings stay the same. */
@Component
class AiModels {
    private static final int KEPT = 16;

    private record Choice(BaobabAiConnection connection, BaobabAiModelOptions options) {}

    private final AiSettingsService settings;
    private final BaobabAiProperties site;
    private final Map<String, BaobabAiProvider> providers = new TreeMap<>();
    private final Map<Choice, ChatModel> models = new LinkedHashMap<>(KEPT, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<Choice, ChatModel> eldest) { return size() > KEPT; }
    };

    AiModels(AiSettingsService settings, BaobabAiProperties site, List<BaobabAiProvider> providers) {
        this.settings = settings;
        this.site = site;
        providers.forEach(provider -> this.providers.put(provider.id(), provider));
    }

    Collection<BaobabAiProvider> providers() { return providers.values(); }

    /** Whether {@code config} names everything needed to answer. */
    boolean configured(AiConfig config) {
        BaobabAiProvider provider = providers.get(config.provider());
        return provider != null && config.model() != null && (!provider.requiresApiKey() || config.apiKey() != null);
    }

    /** The current workspace's settings, refused when the assistant is off or cannot answer. */
    AiConfig ready() {
        if (!site.isEnabled()) throw new BaobabAiException(BaobabAiException.Reason.DISABLED, "The assistant is turned off on this site.");
        AiConfig config = settings.resolve(TenantContext.requireTenantId());
        if (!config.enabled()) {
            throw new BaobabAiException(BaobabAiException.Reason.DISABLED,
                    "The assistant is not turned on for this workspace. An administrator can turn it on in AI Settings.");
        }
        provider(config);
        if (config.model() == null || config.model().isBlank()) {
            throw new BaobabAiException(BaobabAiException.Reason.NOT_CONFIGURED,
                    "The assistant has no model. An administrator can choose one in AI Settings.");
        }
        return config;
    }

    /** The chosen provider, refused when it is missing or needs a key it does not have. */
    BaobabAiProvider provider(AiConfig config) {
        BaobabAiProvider provider = providers.get(config.provider());
        if (provider == null) {
            throw new BaobabAiException(BaobabAiException.Reason.NOT_CONFIGURED,
                    "The assistant provider " + config.provider() + " is not available on this site.");
        }
        if (provider.requiresApiKey() && (config.apiKey() == null || config.apiKey().isBlank())) {
            throw new BaobabAiException(BaobabAiException.Reason.NOT_CONFIGURED,
                    "The assistant has no API key. An administrator can add one in AI Settings.");
        }
        return provider;
    }

    ChatModel model(AiConfig config) {
        Choice choice = new Choice(config.connection(),
                new BaobabAiModelOptions(config.model(), config.effort(), site.getMaxOutputTokens()));
        synchronized (models) {
            return models.computeIfAbsent(choice, wanted -> provider(config).chatModel(wanted.connection(), wanted.options()));
        }
    }
}
