package com.baobab.server.ai;

import com.baobab.core.ai.BaobabAi;
import com.baobab.core.ai.BaobabAiProvider;
import com.baobab.core.context.BaobabExecution;
import com.baobab.core.exception.BaobabAiException;
import com.baobab.core.security.TenantContext;
import com.baobab.core.security.TenantExecution;
import io.micrometer.observation.ObservationRegistry;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.MessageAggregator;
import org.springframework.ai.chat.prompt.ChatOptions;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Flux;

/** {@link BaobabAi} on the model in AI Settings, within the same limits as the assistant. */
@Component
class WorkspaceAi implements BaobabAi {
    private final AiModels models;
    private final AiUsage usage;
    private final ObjectProvider<ObservationRegistry> observations;

    WorkspaceAi(AiModels models, AiUsage usage, ObjectProvider<ObservationRegistry> observations) {
        this.models = models;
        this.usage = usage;
        this.observations = observations;
    }

    @Override
    public boolean available() {
        try {
            models.ready();
            return true;
        } catch (BaobabAiException unavailable) {
            return false;
        }
    }

    @Override
    public ChatClient client() {
        AiConfig config = models.ready();
        return ChatClient.create(new Counted(models.model(config), models.provider(config), config, BaobabExecution.capture()),
                observations.getIfAvailable(() -> ObservationRegistry.NOOP));
    }

    /** Refuses a call past the limits and counts every answer, also one a stream finishes on another thread. */
    private final class Counted implements ChatModel {
        private final ChatModel model;
        private final BaobabAiProvider provider;
        private final AiConfig config;
        private final BaobabExecution caller;
        private final TenantExecution who = TenantContext.requireCurrent();

        Counted(ChatModel model, BaobabAiProvider provider, AiConfig config, BaobabExecution caller) {
            this.model = model;
            this.provider = provider;
            this.config = config;
            this.caller = caller;
        }

        @Override
        public ChatResponse call(Prompt prompt) {
            usage.check(config, who.tenantId(), who.userId());
            ChatResponse reply;
            try {
                reply = model.call(prompt);
            } catch (RuntimeException failure) {
                throw provider.explain(failure);
            }
            count(reply);
            return reply;
        }

        @Override
        public Flux<ChatResponse> stream(Prompt prompt) {
            usage.check(config, who.tenantId(), who.userId());
            return new MessageAggregator().aggregate(model.stream(prompt), reply -> caller.run(() -> count(reply)))
                    .onErrorMap(RuntimeException.class, provider::explain);
        }

        @Override
        public ChatOptions getOptions() { return model.getOptions(); }

        private void count(ChatResponse reply) {
            usage.record(who.tenantId(), who.userId(), reply.getMetadata().getUsage());
        }
    }
}
