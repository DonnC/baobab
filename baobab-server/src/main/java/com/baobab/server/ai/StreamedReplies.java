package com.baobab.server.ai;

import com.baobab.core.exception.BaobabAiException;
import java.util.function.BooleanSupplier;
import java.util.stream.Stream;
import org.springframework.ai.chat.metadata.ChatResponseMetadata;
import org.springframework.ai.chat.metadata.Usage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.MessageAggregator;
import org.springframework.ai.chat.prompt.ChatOptions;
import org.springframework.ai.chat.prompt.Prompt;
import reactor.core.publisher.Flux;

import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.function.UnaryOperator;

/**
 * A model whose plain calls stream: each piece of text is handed over as it arrives, and the caller gets the whole
 * reply at the end. Everything the caller does stays on its own thread, which carries the user, the workspace and
 * their permissions.
 */
record StreamedReplies(ChatModel model, UnaryOperator<RuntimeException> explain, Consumer<String> onText,
                       BooleanSupplier stop, Runnable finished) implements ChatModel {

    StreamedReplies(ChatModel model, UnaryOperator<RuntimeException> explain, Consumer<String> onText) {
        this(model, explain, onText, () -> false, () -> {});
    }

    StreamedReplies(ChatModel model, UnaryOperator<RuntimeException> explain, Consumer<String> onText,
                    BooleanSupplier stop) {
        this(model, explain, onText, stop, () -> {});
    }

    @Override
    public ChatResponse call(Prompt prompt) {
        AtomicReference<ChatResponse> whole = new AtomicReference<>();
        Usage usage = null;
        boolean stopped = false;
        // Closing the stream cancels the provider's request: a stopped answer stops being generated, and paid for.
        try (Stream<ChatResponse> pieces = new MessageAggregator().aggregate(model.stream(prompt), whole::set).toStream()) {
            for (ChatResponse piece : (Iterable<ChatResponse>) pieces::iterator) {
                if (piece.getResult() != null && piece.getResult().getOutput().getText() instanceof String text && !text.isEmpty()) {
                    onText.accept(text);
                }
                if (piece.getMetadata().getUsage() instanceof Usage reported && reported.getTotalTokens() > 0) usage = reported;
                if (stop.getAsBoolean()) {
                    stopped = true;
                    break;
                }
            }
        } catch (RuntimeException failure) {
            throw explain.apply(failure);
        }
        if (stopped) throw new AiStopped(false);
        finished.run();
        ChatResponse reply = whole.get();
        if (reply == null) {
            throw new BaobabAiException(BaobabAiException.Reason.PROVIDER_FAILED, "The model sent an empty answer. Try again.");
        }
        // The aggregate leaves out how much was read from the provider's cache.
        return usage == null ? reply : new ChatResponse(reply.getResults(), ChatResponseMetadata.builder()
                .id(reply.getMetadata().getId()).model(reply.getMetadata().getModel()).usage(usage).build());
    }

    @Override
    public Flux<ChatResponse> stream(Prompt prompt) {
        return model.stream(prompt);
    }

    @Override
    public ChatOptions getOptions() {
        return model.getOptions();
    }
}
