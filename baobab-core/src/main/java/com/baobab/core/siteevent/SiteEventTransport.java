package com.baobab.core.siteevent;

import java.util.function.Consumer;

/** Carries site events between servers: Redis publish and subscribe, or this server only. */
public interface SiteEventTransport {

    void send(String message);

    /** Called once at start; {@code receiver} gets every message, including this server's own. */
    void receive(Consumer<String> receiver);

    boolean sharedBetweenServers();
}
