package com.baobab.server.shared;

import com.baobab.core.siteevent.BaobabSiteEvents;
import com.baobab.core.siteevent.SiteEventTransport;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;

/** Stands in for Redis publish and subscribe between servers in one test: each {@link #server()} is one server. */
public final class TestSiteBus {

    private final List<Consumer<String>> receivers = new CopyOnWriteArrayList<>();

    public BaobabSiteEvents server() {
        return new BaobabSiteEvents(new SiteEventTransport() {
            @Override
            public void send(String message) {
                receivers.forEach(receiver -> receiver.accept(message));
            }

            @Override
            public void receive(Consumer<String> receiver) {
                receivers.add(receiver);
            }

            @Override
            public boolean sharedBetweenServers() {
                return true;
            }
        });
    }
}
