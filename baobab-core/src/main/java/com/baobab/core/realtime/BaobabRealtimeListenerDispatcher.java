package com.baobab.core.realtime;

import org.springframework.context.event.EventListener;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Dispatches published realtime events to registered Baobab realtime listeners.
 *
 * <p>Developers can either implement {@link BaobabRealtimeListener} for a
 * framework-native experience or observe {@link BaobabRealtimePublishedEvent}
 * directly with Spring's event system.</p>
 */
public class BaobabRealtimeListenerDispatcher {

    private final List<BaobabRealtimeListener> listeners;

    public BaobabRealtimeListenerDispatcher(List<BaobabRealtimeListener> listeners) {
        List<BaobabRealtimeListener> ordered = new ArrayList<>(listeners);
        ordered.sort(Comparator.comparingInt(BaobabRealtimeListener::order));
        this.listeners = List.copyOf(ordered);
    }

    @EventListener
    public void handle(BaobabRealtimePublishedEvent event) {
        for (BaobabRealtimeListener listener : listeners) {
            if (listener.supports(event)) {
                listener.onPublished(event);
            }
        }
    }
}
