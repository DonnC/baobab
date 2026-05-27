package com.baobab.core.naming;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Simple in-memory sequence store used during early bootstrap and unit tests.
 *
 * <p>This implementation is intentionally small and thread-safe, but it is not
 * durable across process restarts. Production-ready naming should eventually use
 * a database-backed store or another durable coordination mechanism.</p>
 */
public class InMemorySequenceValueStore implements SequenceValueStore {

    private final Map<SequenceScope, AtomicLong> counters = new ConcurrentHashMap<>();

    @Override
    public long nextValue(SequenceScope scope) {
        return counters.computeIfAbsent(scope, ignored -> new AtomicLong(0L)).incrementAndGet();
    }
}

