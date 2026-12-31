package com.baobab.core.siteevent;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;

/**
 * Site events within this process, for a single local server without Redis. Tests can hand one transport to several
 * {@link BaobabSiteEvents} to act as several servers.
 */
public final class MemorySiteEventTransport implements SiteEventTransport {

    private final List<Consumer<String>> receivers = new CopyOnWriteArrayList<>();

    @Override
    public void send(String message) {
        for (Consumer<String> receiver : receivers) receiver.accept(message);
    }

    @Override
    public void receive(Consumer<String> receiver) {
        receivers.add(receiver);
    }

    @Override
    public boolean sharedBetweenServers() {
        return false;
    }
}
