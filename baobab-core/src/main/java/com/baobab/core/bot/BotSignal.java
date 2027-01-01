package com.baobab.core.bot;

import java.util.Map;

/** What {@link BotRun#waitFor} got: the signal's data, or {@code timedOut} when none came in time. */
public record BotSignal(String name, Map<String, Object> data, boolean timedOut) {

    public static BotSignal timedOut(String name) {
        return new BotSignal(name, Map.of(), true);
    }
}
