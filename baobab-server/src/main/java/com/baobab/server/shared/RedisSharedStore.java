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
