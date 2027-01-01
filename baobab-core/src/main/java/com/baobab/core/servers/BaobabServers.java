package com.baobab.core.servers;

import com.baobab.core.cache.CacheUse;
import java.util.List;

/**
 * The servers running this site, and what is wrong between them. Each server reports itself through the shared store
 * every 20 seconds, so with Redis every server sees every other; without Redis a server sees only itself.
 *
 * <pre>{@code
 * List<BaobabServer> running = Baobab.servers().list();
 * List<String> problems = Baobab.servers().problems();   // plain sentences, empty when all is well
 * }</pre>
 *
 * A server refuses to start when a running server uses a different site key: secrets saved through one could not be
 * read by the other. System Managers of the main workspace only; {@code GET /api/system/servers} gives the same.
 */
public interface BaobabServers {
    /** The running servers, this one first. */
    List<BaobabServer> list();

    /** What is wrong between the servers, in plain sentences; empty when nothing is. */
    List<String> problems();

    /** This server, as it reports itself. */
    BaobabServer thisServer();

    /**
     * Each shared cache's hits and misses added up across the running servers since they started, busiest first.
     * Counted in each server's memory, so reading a cache costs nothing extra.
     */
    List<CacheUse> caches();

    /**
     * Drops every entry of one shared cache in every workspace the running servers used it in, every person's
     * included; the number dropped. Each value is worked out again when next asked for, so this is safe, only slower
     * for a moment.
     */
    long clearCache(String name);
}
