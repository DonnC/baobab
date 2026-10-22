package com.baobab.core.realtime;

/**
 * Framework-level listener contract for developers who want a clean Baobab
 * entry point for published realtime events.
 */
public interface BaobabRealtimeListener {

    default int order() {
        return 100;
    }

    default boolean supports(BaobabRealtimePublishedEvent event) {
        return event != null;
    }

    void onPublished(BaobabRealtimePublishedEvent event);
}
