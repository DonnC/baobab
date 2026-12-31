package com.baobab.core.shared;

import java.time.Duration;
import java.util.Iterator;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The shared store kept in this server's memory, for a local server started without Redis. Other servers do not see
 * it, so a site with several servers needs Redis. Holds at most {@code maxEntries}; when full, expired values go first,
 * and a new value that still does not fit is not kept, as a cache miss.
 */
public final class MemorySharedStore implements BaobabSharedStore {

    private static final Logger log = LoggerFactory.getLogger(MemorySharedStore.class);
    private static final int SWEEP_EVERY = 1_000;

    private record Entry(String value, long expiresAt) {
        boolean expired(long now) {
            return now - expiresAt >= 0;
        }
    }

    private final Map<String, Entry> entries = new ConcurrentHashMap<>();
    private final Map<String, Map<String, Entry>> groups = new ConcurrentHashMap<>();
    private final Map<String, MemoryStream> streams = new ConcurrentHashMap<>();
    private final Map<String, Kept<Map<String, Double>>> rankings = new ConcurrentHashMap<>();
    private final Map<String, Kept<java.util.Set<String>>> uniques = new ConcurrentHashMap<>();

    /** A ranking or unique count, and when it lapses. */
    private static final class Kept<T> {
        final T value;
        volatile long expiresAt;

        Kept(T value) {
            this.value = value;
        }

        boolean expired(long now) {
            return now - expiresAt >= 0;
        }
    }

    /** A stream kept in memory: its entries oldest first, and each group's place and pending entries. */
    private static final class MemoryStream {
        final java.util.ArrayDeque<StreamEntry> entries = new java.util.ArrayDeque<>();
        final Map<String, String> delivered = new java.util.HashMap<>();
        final Map<String, Map<String, long[]>> pending = new java.util.HashMap<>();
        long lastMillis;
        long sequence;
    }

    private static int compareIds(String left, String right) {
        String[] a = left.split("-", 2);
        String[] b = right.split("-", 2);
        int major = Long.compare(Long.parseLong(a[0]), Long.parseLong(b[0]));
        return major != 0 ? major : Long.compare(Long.parseLong(a[1]), Long.parseLong(b[1]));
    }
    private final AtomicInteger writes = new AtomicInteger();
    private final int maxEntries;
    private volatile boolean warnedFull;

    public MemorySharedStore(int maxEntries) {
        if (maxEntries < 1) throw new IllegalArgumentException("maxEntries must be at least 1");
        this.maxEntries = maxEntries;
    }

    @Override
    public @Nullable String get(String key) {
        Entry entry = live(key);
        return entry == null ? null : entry.value();
    }

    @Override
    public void set(String key, String value, Duration ttl) {
        if (roomFor(key)) entries.put(key, new Entry(value, expiry(ttl)));
    }

    @Override
    public boolean setIfAbsent(String key, String value, Duration ttl) {
        if (!roomFor(key)) return false;
        long now = System.nanoTime();
        Entry created = new Entry(value, expiry(ttl));
        Entry result = entries.compute(key, (k, old) -> old == null || old.expired(now) ? created : old);
        return result == created;
    }

    @Override
    public boolean delete(String key) {
        Entry removed = entries.remove(key);
        return removed != null && !removed.expired(System.nanoTime());
    }

    @Override
    public boolean deleteIfEquals(String key, String expected) {
        long now = System.nanoTime();
        boolean[] done = {false};
        entries.computeIfPresent(key, (k, old) -> {
            if (old.expired(now)) return null;
            if (!old.value().equals(expected)) return old;
            done[0] = true;
            return null;
        });
        return done[0];
    }

    @Override
    public boolean expireIfEquals(String key, String expected, Duration ttl) {
        long now = System.nanoTime();
        boolean[] done = {false};
        entries.computeIfPresent(key, (k, old) -> {
            if (old.expired(now)) return null;
            if (!old.value().equals(expected)) return old;
            done[0] = true;
            return new Entry(old.value(), expiry(ttl));
        });
        return done[0];
    }

    @Override
    public long deleteByPrefix(String prefix) {
        long now = System.nanoTime();
        long deleted = 0;
        for (Iterator<Map.Entry<String, Entry>> it = entries.entrySet().iterator(); it.hasNext(); ) {
            Map.Entry<String, Entry> entry = it.next();
            if (entry.getKey().startsWith(prefix)) {
                if (!entry.getValue().expired(now)) deleted++;
                it.remove();
            }
        }
        groups.keySet().removeIf(key -> key.startsWith(prefix));
        streams.keySet().removeIf(key -> key.startsWith(prefix));
        rankings.keySet().removeIf(key -> key.startsWith(prefix));
        uniques.keySet().removeIf(key -> key.startsWith(prefix));
        return deleted;
    }

    @Override
    public java.util.List<@Nullable String> getAll(java.util.List<String> keys) {
        java.util.List<@Nullable String> values = new java.util.ArrayList<>(keys.size());
        for (String key : keys) values.add(get(key));
        return values;
    }

    @Override
    public synchronized long increment(String key, long by, Duration ttl) {
        Entry entry = live(key);
        long value = (entry == null ? 0 : Long.parseLong(entry.value())) + by;
        if (entry != null) entries.put(key, new Entry(Long.toString(value), entry.expiresAt()));
        else if (roomFor(key)) entries.put(key, new Entry(Long.toString(value), expiry(ttl)));
        return value;
    }

    @Override
    public synchronized long[] rateHit(String current, String previous, long limit, long cost, double previousWeight, Duration ttl) {
        long now = number(current);
        long before = number(previous);
        if (before * previousWeight + now + cost > limit) return new long[] {0, now, before};
        return new long[] {1, increment(current, cost, ttl), before};
    }

    @Override
    public synchronized long[] attemptHit(String key, long limit, long cost, Duration window) {
        Entry entry = live(key);
        long count = entry == null ? 0 : Long.parseLong(entry.value());
        if (count >= limit) return new long[] {0, count, left(entry)};
        long counted = increment(key, cost, window);
        return new long[] {1, counted, left(live(key))};
    }

    @Override
    public long[] attemptPeek(String key) {
        Entry entry = live(key);
        return entry == null ? new long[] {0, 0} : new long[] {Long.parseLong(entry.value()), left(entry)};
    }

    private long number(String key) {
        Entry entry = live(key);
        return entry == null ? 0 : Long.parseLong(entry.value());
    }

    private static long left(@Nullable Entry entry) {
        return entry == null ? 0 : Math.max(1, (entry.expiresAt() - System.nanoTime()) / 1_000_000);
    }

    @Override
    public boolean sharedBetweenServers() {
        return false;
    }

    @Override
    public @Nullable String getAndDelete(String key) {
        Entry removed = entries.remove(key);
        return removed == null || removed.expired(System.nanoTime()) ? null : removed.value();
    }

    @Override
    public void entryPut(String key, String entry, String value, Duration ttl) {
        Entry stored = new Entry(value, expiry(ttl));
        if (!groups.containsKey(key) && groups.size() >= maxEntries) {
            long now = System.nanoTime();
            groups.values().forEach(group -> group.values().removeIf(old -> old.expired(now)));
            groups.values().removeIf(Map::isEmpty);
            if (groups.size() >= maxEntries) return;
        }
        groups.compute(key, (k, group) -> {
            Map<String, Entry> live = group == null ? new ConcurrentHashMap<>() : group;
            long now = System.nanoTime();
            live.values().removeIf(old -> old.expired(now));
            if (live.containsKey(entry) || live.size() < MAX_GROUP_ENTRIES) live.put(entry, stored);
            return live;
        });
    }

    @Override
    public Map<String, String> entries(String key) {
        Map<String, Entry> group = groups.get(key);
        if (group == null) return Map.of();
        long now = System.nanoTime();
        Map<String, String> live = new java.util.LinkedHashMap<>();
        group.forEach((entry, stored) -> {
            if (stored.expired(now)) group.remove(entry, stored);
            else live.put(entry, stored.value());
        });
        if (group.isEmpty()) groups.remove(key, group);
        return live;
    }

    @Override
    public boolean permitTake(String key, String holder, Duration lease, int max) {
        boolean[] taken = {false};
        groups.compute(key, (k, group) -> {
            Map<String, Entry> live = group == null ? new ConcurrentHashMap<>() : group;
            long now = System.nanoTime();
            live.values().removeIf(old -> old.expired(now));
            if (live.size() < max || live.containsKey(holder)) {
                live.put(holder, new Entry("1", expiry(lease)));
                taken[0] = true;
            }
            return live.isEmpty() ? null : live;
        });
        return taken[0];
    }

    @Override
    public boolean entryDelete(String key, String entry) {
        Map<String, Entry> group = groups.get(key);
        return group != null && group.remove(entry) != null;
    }

    @Override
    public String streamAdd(String key, String value, long maxLength) {
        MemoryStream stream = streams.computeIfAbsent(key, k -> new MemoryStream());
        synchronized (stream) {
            long now = System.currentTimeMillis();
            if (now > stream.lastMillis) {
                stream.lastMillis = now;
                stream.sequence = 0;
            } else {
                stream.sequence++;
            }
            String id = stream.lastMillis + "-" + stream.sequence;
            stream.entries.addLast(new StreamEntry(id, value));
            while (stream.entries.size() > Math.max(1, maxLength)) stream.entries.removeFirst();
            return id;
        }
    }

    @Override
    public java.util.List<StreamEntry> streamRead(String key, String group, String consumer, int count) {
        MemoryStream stream = streams.computeIfAbsent(key, k -> new MemoryStream());
        synchronized (stream) {
            String last = stream.delivered.computeIfAbsent(group, g -> stream.entries.isEmpty() ? "0-0" : stream.entries.getLast().id());
            java.util.List<StreamEntry> found = new java.util.ArrayList<>();
            for (StreamEntry entry : stream.entries) {
                if (found.size() >= count) break;
                if (compareIds(entry.id(), last) > 0) found.add(entry);
            }
            if (!found.isEmpty()) {
                stream.delivered.put(group, found.getLast().id());
                Map<String, long[]> pending = stream.pending.computeIfAbsent(group, g -> new java.util.LinkedHashMap<>());
                long now = System.currentTimeMillis();
                found.forEach(entry -> pending.put(entry.id() + " " + consumer, new long[] {now}));
            }
            return found;
        }
    }

    @Override
    public java.util.List<StreamEntry> streamClaim(String key, String group, String consumer, Duration idle, int count) {
        MemoryStream stream = streams.get(key);
        if (stream == null) return java.util.List.of();
        synchronized (stream) {
            Map<String, long[]> pending = stream.pending.getOrDefault(group, Map.of());
            long now = System.currentTimeMillis();
            Map<String, StreamEntry> byId = new java.util.HashMap<>();
            stream.entries.forEach(entry -> byId.put(entry.id(), entry));
            java.util.List<StreamEntry> claimed = new java.util.ArrayList<>();
            for (String held : java.util.List.copyOf(pending.keySet())) {
                if (claimed.size() >= count) break;
                if (now - pending.get(held)[0] < idle.toMillis()) continue;
                String id = held.substring(0, held.indexOf(' '));
                pending.remove(held);
                StreamEntry entry = byId.get(id);
                if (entry == null) continue; // Trimmed away.
                pending.put(id + " " + consumer, new long[] {now});
                claimed.add(entry);
            }
            return claimed;
        }
    }

    @Override
    public void streamAck(String key, String group, java.util.List<String> ids) {
        MemoryStream stream = streams.get(key);
        if (stream == null) return;
        synchronized (stream) {
            Map<String, long[]> pending = stream.pending.getOrDefault(group, Map.of());
            java.util.Set<String> done = java.util.Set.copyOf(ids);
            pending.keySet().removeIf(held -> done.contains(held.substring(0, held.indexOf(' '))));
        }
    }

    @Override
    public java.util.List<StreamEntry> streamRange(String key, @Nullable String after, int count) {
        MemoryStream stream = streams.get(key);
        if (stream == null) return java.util.List.of();
        synchronized (stream) {
            java.util.List<StreamEntry> found = new java.util.ArrayList<>();
            for (StreamEntry entry : stream.entries) {
                if (found.size() >= count) break;
                if (after == null || compareIds(entry.id(), after) > 0) found.add(entry);
            }
            return found;
        }
    }

    private @Nullable Entry live(String key) {
        Entry entry = entries.get(key);
        if (entry != null && entry.expired(System.nanoTime())) {
            entries.remove(key, entry);
            return null;
        }
        return entry;
    }

    private boolean roomFor(String key) {
        if (writes.incrementAndGet() % SWEEP_EVERY == 0) sweep();
        if (entries.size() < maxEntries || entries.containsKey(key)) return true;
        sweep();
        if (entries.size() < maxEntries) return true;
        if (!warnedFull) {
            warnedFull = true;
            log.warn("The in-memory shared store is full ({} values); new values are not kept until some expire. "
                    + "Use Redis (baobab.redis.*) for a real site.", maxEntries);
        }
        return false;
    }

    private void sweep() {
        long now = System.nanoTime();
        entries.entrySet().removeIf(entry -> entry.getValue().expired(now));
    }

    private static long expiry(Duration ttl) {
        if (ttl == null || !ttl.isPositive()) throw new IllegalArgumentException("Every shared value needs a positive expiry.");
        return System.nanoTime() + Math.min(ttl.toNanos(), Long.MAX_VALUE / 4);
    }

    @Override
    public double rankAdd(String key, String member, double delta, int keep, Duration ttl) {
        double[] score = new double[1];
        long now = System.nanoTime();
        if (!rankings.containsKey(key) && rankings.size() >= maxEntries) {
            rankings.values().removeIf(old -> old.expired(now));
            if (rankings.size() >= maxEntries) return delta;
        }
        rankings.compute(key, (k, kept) -> {
            Kept<Map<String, Double>> live = kept == null || kept.expired(now) ? new Kept<>(new ConcurrentHashMap<>()) : kept;
            score[0] = live.value.merge(member, delta, Double::sum);
            if (live.value.size() > keep) {
                live.value.entrySet().stream().sorted(Map.Entry.comparingByValue())
                        .limit(live.value.size() - keep).map(Map.Entry::getKey).toList().forEach(live.value::remove);
            }
            live.expiresAt = expiry(ttl);
            return live;
        });
        return score[0];
    }

    @Override
    public java.util.List<Ranked> rankTop(String key, int count) {
        Kept<Map<String, Double>> kept = rankings.get(key);
        if (kept == null || kept.expired(System.nanoTime())) return java.util.List.of();
        return kept.value.entrySet().stream()
                .sorted(Map.Entry.<String, Double>comparingByValue().reversed().thenComparing(Map.Entry.comparingByKey()))
                .limit(count).map(entry -> new Ranked(entry.getKey(), entry.getValue())).toList();
    }

    @Override
    public @Nullable Double rankScore(String key, String member) {
        Kept<Map<String, Double>> kept = rankings.get(key);
        return kept == null || kept.expired(System.nanoTime()) ? null : kept.value.get(member);
    }

    @Override
    public boolean rankRemove(String key, String member) {
        boolean[] removed = new boolean[1];
        rankings.computeIfPresent(key, (k, kept) -> {
            removed[0] = kept.value.remove(member) != null;
            return kept;
        });
        return removed[0];
    }

    @Override
    public boolean uniqueAdd(String key, String member, Duration ttl) {
        boolean[] added = new boolean[1];
        long now = System.nanoTime();
        if (!uniques.containsKey(key) && uniques.size() >= maxEntries) {
            uniques.values().removeIf(old -> old.expired(now));
            if (uniques.size() >= maxEntries) return false;
        }
        uniques.compute(key, (k, kept) -> {
            Kept<java.util.Set<String>> live = kept == null || kept.expired(now) ? new Kept<>(ConcurrentHashMap.newKeySet()) : kept;
            added[0] = live.value.add(member);
            live.expiresAt = expiry(ttl);
            return live;
        });
        return added[0];
    }

    @Override
    public long uniqueCount(java.util.List<String> keys) {
        long now = System.nanoTime();
        java.util.Set<String> all = new java.util.HashSet<>();
        for (String key : keys) {
            Kept<java.util.Set<String>> kept = uniques.get(key);
            if (kept != null && !kept.expired(now)) all.addAll(kept.value);
        }
        return all.size();
    }
}
