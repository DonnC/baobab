package com.baobab.server.shared;

import com.baobab.core.shared.BaobabSharedStore;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.springframework.data.redis.core.Cursor;
import org.springframework.data.redis.core.ScanOptions;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.data.redis.core.script.RedisScript;

/** The shared store in Redis. Compare-and-change steps run as small Lua scripts, so they are single steps in Redis. */
public final class RedisSharedStore implements BaobabSharedStore {

    private static final int BATCH = 500;
    private static final RedisScript<Long> DELETE_IF_EQUALS = new DefaultRedisScript<>(
            "if redis.call('get', KEYS[1]) == ARGV[1] then return redis.call('del', KEYS[1]) else return 0 end", Long.class);
    private static final RedisScript<Long> EXPIRE_IF_EQUALS = new DefaultRedisScript<>(
            "if redis.call('get', KEYS[1]) == ARGV[1] then return redis.call('pexpire', KEYS[1], ARGV[2]) else return 0 end",
            Long.class);

    private static final RedisScript<Long> ENTRY_PUT = new DefaultRedisScript<>(
            "if redis.call('hlen', KEYS[1]) >= tonumber(ARGV[4]) and redis.call('hexists', KEYS[1], ARGV[1]) == 0 then return 0 end "
                    + "redis.call('hset', KEYS[1], ARGV[1], ARGV[2]) "
                    + "redis.call('hpexpire', KEYS[1], ARGV[3], 'FIELDS', 1, ARGV[1]) "
                    + "if redis.call('pttl', KEYS[1]) < tonumber(ARGV[3]) then redis.call('pexpire', KEYS[1], ARGV[3]) end return 1",
            Long.class);

    private static final RedisScript<Long> INCREMENT = new DefaultRedisScript<>(
            "local v = redis.call('incrby', KEYS[1], ARGV[1]) "
                    + "if redis.call('pttl', KEYS[1]) < 0 then redis.call('pexpire', KEYS[1], ARGV[2]) end return v", Long.class);
    @SuppressWarnings("rawtypes")
    private static final RedisScript<List> RATE_HIT = new DefaultRedisScript<>(
            "local c = tonumber(redis.call('get', KEYS[1]) or '0') local p = tonumber(redis.call('get', KEYS[2]) or '0') "
                    + "local cost = tonumber(ARGV[2]) "
                    + "if p * tonumber(ARGV[3]) + c + cost > tonumber(ARGV[1]) then return {0, c, p} end "
                    + "c = redis.call('incrby', KEYS[1], cost) "
                    + "if redis.call('pttl', KEYS[1]) < 0 then redis.call('pexpire', KEYS[1], ARGV[4]) end return {1, c, p}", List.class);
    @SuppressWarnings("rawtypes")
    private static final RedisScript<List> ATTEMPT_HIT = new DefaultRedisScript<>(
            "local c = tonumber(redis.call('get', KEYS[1]) or '0') "
                    + "if c >= tonumber(ARGV[1]) then return {0, c, redis.call('pttl', KEYS[1])} end "
                    + "c = redis.call('incrby', KEYS[1], ARGV[2]) "
                    + "if redis.call('pttl', KEYS[1]) < 0 then redis.call('pexpire', KEYS[1], ARGV[3]) end "
                    + "return {1, c, redis.call('pttl', KEYS[1])}", List.class);

    private final StringRedisTemplate redis;
    private final String prefix;

    public RedisSharedStore(StringRedisTemplate redis, String keyPrefix) {
        this.redis = redis;
        this.prefix = keyPrefix + ':';
    }

    @Override
    public @Nullable String get(String key) {
        return redis.opsForValue().get(prefix + key);
    }

    @Override
    public void set(String key, String value, Duration ttl) {
        redis.opsForValue().set(prefix + key, value, positive(ttl));
    }

    @Override
    public boolean setIfAbsent(String key, String value, Duration ttl) {
        return Boolean.TRUE.equals(redis.opsForValue().setIfAbsent(prefix + key, value, positive(ttl)));
    }

    @Override
    public boolean delete(String key) {
        return Boolean.TRUE.equals(redis.delete(prefix + key));
    }

    @Override
    public boolean deleteIfEquals(String key, String expected) {
        Long deleted = redis.execute(DELETE_IF_EQUALS, List.of(prefix + key), expected);
        return deleted != null && deleted > 0;
    }

    @Override
    public boolean expireIfEquals(String key, String expected, Duration ttl) {
        Long done = redis.execute(EXPIRE_IF_EQUALS, List.of(prefix + key), expected, Long.toString(positive(ttl).toMillis()));
        return done != null && done > 0;
    }

    /** Walks the matching keys with SCAN, never KEYS, and unlinks them a batch at a time. */
    @Override
    public long deleteByPrefix(String keyPrefix) {
        ScanOptions options = ScanOptions.scanOptions().match(glob(prefix + keyPrefix) + "*").count(BATCH).build();
        long deleted = 0;
        List<String> batch = new ArrayList<>(BATCH);
        try (Cursor<String> keys = redis.scan(options)) {
            while (keys.hasNext()) {
                batch.add(keys.next());
                if (batch.size() == BATCH) {
                    deleted += unlink(batch);
                }
            }
        }
        return deleted + unlink(batch);
    }

    @Override
    public List<@Nullable String> getAll(List<String> keys) {
        if (keys.isEmpty()) return List.of();
        List<String> values = redis.opsForValue().multiGet(keys.stream().map(key -> prefix + key).toList());
        return values == null ? java.util.Collections.nCopies(keys.size(), null) : values;
    }

    @Override
    public void entryPut(String key, String entry, String value, Duration ttl) {
        redis.execute(ENTRY_PUT, List.of(prefix + key), entry, value, Long.toString(positive(ttl).toMillis()),
                Integer.toString(MAX_GROUP_ENTRIES));
    }

    @Override
    public java.util.Map<String, String> entries(String key) {
        java.util.Map<Object, Object> found = redis.opsForHash().entries(prefix + key);
        java.util.Map<String, String> live = new java.util.LinkedHashMap<>();
        found.forEach((entry, value) -> live.put(String.valueOf(entry), String.valueOf(value)));
        return live;
    }

    @Override
    public boolean entryDelete(String key, String entry) {
        return redis.opsForHash().delete(prefix + key, entry) > 0;
    }

    @Override
    public long increment(String key, long by, Duration ttl) {
        Long value = redis.execute(INCREMENT, List.of(prefix + key), Long.toString(by), Long.toString(positive(ttl).toMillis()));
        return value == null ? 0 : value;
    }

    @Override
    public long[] rateHit(String current, String previous, long limit, long cost, double previousWeight, Duration ttl) {
        return numbers(redis.execute(RATE_HIT, List.of(prefix + current, prefix + previous), Long.toString(limit),
                Long.toString(cost), Double.toString(previousWeight), Long.toString(positive(ttl).toMillis())), 3);
    }

    @Override
    public long[] attemptHit(String key, long limit, long cost, Duration window) {
        long[] result = numbers(redis.execute(ATTEMPT_HIT, List.of(prefix + key), Long.toString(limit), Long.toString(cost),
                Long.toString(positive(window).toMillis())), 3);
        result[2] = Math.max(0, result[2]);
        return result;
    }

    @Override
    public long[] attemptPeek(String key) {
        String value = redis.opsForValue().get(prefix + key);
        if (value == null) return new long[] {0, 0};
        Long left = redis.getExpire(prefix + key, java.util.concurrent.TimeUnit.MILLISECONDS);
        return new long[] {Long.parseLong(value), left == null ? 0 : Math.max(0, left)};
    }

    private static long[] numbers(@Nullable List<?> values, int size) {
        long[] out = new long[size];
        if (values == null) return out;
        for (int i = 0; i < size && i < values.size(); i++) out[i] = ((Number) values.get(i)).longValue();
        return out;
    }

    @Override
    public boolean sharedBetweenServers() {
        return true;
    }

    private long unlink(List<String> batch) {
        if (batch.isEmpty()) return 0;
        Long removed = redis.unlink(batch);
        batch.clear();
        return removed == null ? 0 : removed;
    }

    private static Duration positive(Duration ttl) {
        if (ttl == null || !ttl.isPositive()) throw new IllegalArgumentException("Every shared value needs a positive expiry.");
        return ttl.toMillis() < 1 ? Duration.ofMillis(1) : ttl;
    }

    private static String glob(String text) {
        StringBuilder out = new StringBuilder(text.length());
        for (char c : text.toCharArray()) {
            if (c == '*' || c == '?' || c == '[' || c == ']' || c == '\\') out.append('\\');
            out.append(c);
        }
        return out.toString();
    }
}
