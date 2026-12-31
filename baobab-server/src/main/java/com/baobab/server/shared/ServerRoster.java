package com.baobab.server.shared;

import com.baobab.core.exception.BaobabConfigurationException;
import com.baobab.core.servers.BaobabServer;
import com.baobab.core.servers.BaobabServers;
import com.baobab.core.shared.BaobabSharedStore;
import com.baobab.core.shared.SharedKeys;
import com.baobab.core.utils.BaobabJsonUtils;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Every server reports itself to the others through the shared store every {@link #EVERY}; a server that stops
 * reporting leaves the list after {@link #KEPT}. Three mistakes that cost data or work are caught here:
 * <ul>
 *   <li><b>different site keys</b>: a server whose key is not the one running servers use refuses to start;</li>
 *   <li><b>a files folder that is not shared</b>: each server leaves a marker in its files folder and looks for the
 *       others' markers in its own, so a missing mount shows before uploads go missing;</li>
 *   <li><b>no server running jobs</b>, and versions that differ (expected only during a rolling upgrade).</li>
 * </ul>
 * Problems are logged once when they appear and listed by {@link #problems()}.
 */
public class ServerRoster implements BaobabServers {
    private static final Logger log = LoggerFactory.getLogger(ServerRoster.class);
    static final Duration EVERY = Duration.ofSeconds(20);
    static final Duration KEPT = Duration.ofSeconds(70);
    /** The folder of markers inside the files folder; markers older than this are old runs' and are removed. */
    static final String MARKERS = ".servers";
    private static final Duration OLD_MARKER = Duration.ofDays(1);
    private static final String KEY = SharedKeys.of(SharedKeys.SITE, "server", "roster", "live");

    private final BaobabSharedStore store;
    private final Supplier<@Nullable String> siteKey;
    private final @Nullable Path filesRoot;
    private final boolean runsJobs;
    private final String version;
    private final String host;
    private final int port;
    private final Clock clock;
    private final Runnable accessCheck;
    private Supplier<List<com.baobab.core.cache.CacheUse>> cacheUses = List::of;
    private java.util.function.BiFunction<String, java.util.Collection<String>, Long> cacheClear = (name, scopes) -> 0L;
    private final String id = UUID.randomUUID().toString().substring(0, 8);
    private final Instant startedAt;
    private volatile BaobabServer me;
    private volatile Set<String> reported = Set.of();

    /**
     * @param filesRoot   the files folder when uploads go to the folder store; null for other stores
     * @param accessCheck refuses callers who may not see the servers
     */
    public ServerRoster(BaobabSharedStore store, Supplier<@Nullable String> siteKey, @Nullable Path filesRoot, boolean runsJobs,
                        String version, String host, int port, Clock clock, Runnable accessCheck) {
        this.store = store;
        this.siteKey = siteKey;
        this.filesRoot = filesRoot == null ? null : filesRoot.toAbsolutePath().normalize();
        this.runsJobs = runsJobs;
        this.version = version;
        this.host = host;
        this.port = port;
        this.clock = clock;
        this.accessCheck = accessCheck;
        this.startedAt = clock.instant();
        this.me = describe(List.of());
    }

    /** Where this server's cache counts come from, and how a cache is cleared. */
    public ServerRoster caches(Supplier<List<com.baobab.core.cache.CacheUse>> uses,
                               java.util.function.BiFunction<String, java.util.Collection<String>, Long> clear) {
        this.cacheUses = uses;
        this.cacheClear = clear;
        this.me = describe(me.cannotSeeFilesOf());
        return this;
    }

    @Override
    public List<com.baobab.core.cache.CacheUse> caches() {
        accessCheck.run();
        Map<String, long[]> sums = new LinkedHashMap<>();
        Map<String, Set<String>> scopes = new LinkedHashMap<>();
        for (BaobabServer server : all()) {
            for (var use : server.caches()) {
                long[] sum = sums.computeIfAbsent(use.name(), name -> new long[2]);
                sum[0] += use.hits();
                sum[1] += use.misses();
                scopes.computeIfAbsent(use.name(), name -> new java.util.TreeSet<>()).addAll(use.scopes());
            }
        }
        return sums.entrySet().stream()
                .map(entry -> new com.baobab.core.cache.CacheUse(entry.getKey(), entry.getValue()[0], entry.getValue()[1], List.copyOf(scopes.get(entry.getKey()))))
                .sorted(Comparator.comparingLong((com.baobab.core.cache.CacheUse use) -> use.hits() + use.misses()).reversed())
                .toList();
    }

    /** Checks that the caller may see the servers' inner workings: a System Manager of the main workspace. */
    public void requireOperator() {
        accessCheck.run();
    }

    @Override
    public long clearCache(String name) {
        accessCheck.run();
        Set<String> scopes = new LinkedHashSet<>();
        for (BaobabServer server : all()) {
            for (var use : server.caches()) if (use.name().equals(name)) scopes.addAll(use.scopes());
        }
        long dropped = scopes.isEmpty() ? 0 : cacheClear.apply(name, scopes);
        log.info("Cleared {} entries of shared cache {} in {}", dropped, name, scopes);
        return dropped;
    }

    /** Joins the list: refuses when a running server uses another site key, then leaves a marker and reports. */
    public void start() {
        String mine = siteKey.get();
        if (mine != null) {
            for (BaobabServer other : others()) {
                if (other.siteKey() != null && !mine.equals(other.siteKey())) {
                    throw new BaobabConfigurationException("This server's site key (" + mine + ") is not the one server "
                            + other.host() + ":" + other.port() + " uses (" + other.siteKey() + "): a secret saved through one "
                            + "could not be read by the other. Give every server the same key, in BAOBAB_SECRET_KEY or the same "
                            + ".baobab/keys folder. If this is a different site, give it its own BAOBAB_REDIS_KEY_PREFIX.");
                }
            }
        }
        writeMarker();
        beat();
    }

    /** Reports again, checks the others' files markers, and logs problems that are new. */
    @org.springframework.scheduling.annotation.Scheduled(fixedDelay = 20_000, initialDelay = 20_000)
    public void beat() {
        List<BaobabServer> others = others();
        List<String> unseen = new ArrayList<>();
        if (filesRoot != null) {
            for (BaobabServer other : others) {
                if (other.filesShared() && !Files.exists(marker(other.id()))) unseen.add(other.host() + ":" + other.port());
            }
            removeOldMarkers();
        }
        me = describe(unseen);
        store.entryPut(KEY, id, BaobabJsonUtils.toJson(me), KEPT);
        Set<String> now = new LinkedHashSet<>(problemsOf(all()));
        for (String problem : now) if (!reported.contains(problem)) log.warn("Servers: {}", problem);
        reported = Set.copyOf(now);
    }

    /** Leaves the list at once, as on a clean stop. */
    public void stop() {
        try {
            store.entryDelete(KEY, id);
            if (filesRoot != null) Files.deleteIfExists(marker(id));
        } catch (IOException | RuntimeException leaving) {
            log.debug("Could not leave the server list cleanly; it expires on its own: {}", leaving.getMessage());
        }
    }

    @Override
    public List<BaobabServer> list() {
        accessCheck.run();
        return all();
    }

    @Override
    public List<String> problems() {
        accessCheck.run();
        return problemsOf(all());
    }

    @Override
    public BaobabServer thisServer() {
        accessCheck.run();
        return me;
    }

    /** Whether the servers share one store, so that each sees the others; false with the in-memory store. */
    public boolean sharedStore() {
        return store.sharedBetweenServers();
    }

    private List<BaobabServer> all() {
        List<BaobabServer> servers = new ArrayList<>();
        servers.add(me);
        servers.addAll(others());
        return servers;
    }

    private List<BaobabServer> others() {
        Instant oldest = clock.instant().minus(KEPT);
        return store.entries(KEY).entrySet().stream()
                .filter(entry -> !entry.getKey().equals(id))
                .flatMap(entry -> BaobabJsonUtils.tryFromJson(entry.getValue(), BaobabServer.class).stream())
                .filter(server -> server.lastSeen().isAfter(oldest))
                .sorted(Comparator.comparing(BaobabServer::startedAt))
                .toList();
    }

    static List<String> problemsOf(List<BaobabServer> servers) {
        List<String> problems = new ArrayList<>();
        Map<String, List<String>> byKey = new LinkedHashMap<>();
        Map<String, List<String>> byVersion = new java.util.TreeMap<>();
        for (BaobabServer server : servers) {
            if (server.siteKey() != null) byKey.computeIfAbsent(server.siteKey(), key -> new ArrayList<>()).add(name(server));
            byVersion.computeIfAbsent(server.version(), key -> new ArrayList<>()).add(name(server));
        }
        if (byKey.size() > 1) {
            problems.add("Servers use different site keys (" + grouped(byKey) + "): a secret saved through one cannot be read "
                    + "by another. Give every server the same key, in BAOBAB_SECRET_KEY or the same .baobab/keys folder.");
        }
        for (BaobabServer server : servers) {
            if (!server.cannotSeeFilesOf().isEmpty()) {
                problems.add(name(server) + " cannot see the files folder of " + String.join(", ", server.cannotSeeFilesOf())
                        + ": a file uploaded through one is not found by the other. Point BAOBAB_FILES_PATH on every server at "
                        + "one shared folder.");
            }
        }
        if (servers.stream().noneMatch(BaobabServer::runsJobs)) {
            problems.add("No server runs background jobs: exports, imports and schedules wait. Set BAOBAB_SCHEDULING_ENABLED "
                    + "to true on at least one server.");
        }
        if (byVersion.size() > 1) {
            problems.add("Servers run different versions (" + grouped(byVersion) + "). That is expected during a rolling "
                    + "upgrade; finish it soon.");
        }
        return problems;
    }

    private static String name(BaobabServer server) {
        return server.host() + ":" + server.port();
    }

    private static String grouped(Map<String, List<String>> groups) {
        return String.join("; ", groups.entrySet().stream().map(group -> group.getKey() + " on " + String.join(", ", group.getValue())).toList());
    }

    private BaobabServer describe(List<String> unseen) {
        return new BaobabServer(id, host, port, version, startedAt, clock.instant(), runsJobs, siteKey.get(), filesRoot != null, unseen,
                cacheUses == null ? List.of() : cacheUses.get());
    }

    private Path marker(String server) {
        return filesRoot.resolve(MARKERS).resolve(server);
    }

    private void writeMarker() {
        if (filesRoot == null) return;
        try {
            Files.createDirectories(filesRoot.resolve(MARKERS));
            Files.writeString(marker(id), host + ":" + port + " " + startedAt);
        } catch (IOException failed) {
            log.warn("Could not write this server's marker in the files folder {}: {}", filesRoot, failed.getMessage());
        }
    }

    private void removeOldMarkers() {
        Path folder = filesRoot.resolve(MARKERS);
        if (!Files.isDirectory(folder)) return;
        Instant old = clock.instant().minus(OLD_MARKER);
        try (Stream<Path> markers = Files.list(folder).limit(1_000)) {
            markers.filter(path -> !path.getFileName().toString().equals(id)).forEach(path -> {
                try {
                    if (Files.getLastModifiedTime(path).toInstant().isBefore(old)) Files.deleteIfExists(path);
                } catch (IOException ignored) {
                    // Another server removed it first.
                }
            });
        } catch (IOException ignored) {
            // Checked again on the next report.
        }
    }
}
