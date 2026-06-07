package com.baobab.core.hooks;

import com.baobab.core.document.BaobabDocument;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;

import java.util.List;

@Component
public class AsyncHookDispatcher {

    /**
     * Executes AFTER_ events in a non-blocking thread so the main request returns
     * instantly.
     */
    @Async("baobabTaskExecutor")
    public void dispatch(List<DocumentHook> systemHandlers, List<DocumentHook> specificHandlers,
            BaobabDocument document, HookContext context) {
        if (systemHandlers != null) {
            systemHandlers.forEach(handler -> handler.run(document, context));
        }
        if (specificHandlers != null) {
            specificHandlers.forEach(handler -> handler.run(document, context));
        }
    }
}
