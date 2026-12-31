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

    /** Holders are fields whose value is when their lease ends (server time), so the count never includes lapsed ones. */
    private static final RedisScript<Long> PERMIT_TAKE = new DefaultRedisScript<>(
            "local t = redis.call('time') local now = t[1] * 1000 + math.floor(t[2] / 1000) "
                    + "local all = redis.call('hgetall', KEYS[1]) local live = 0 local mine = false "
                    + "for i = 1, #all, 2 do if tonumber(all[i + 1]) > now then live = live + 1 if all[i] == ARGV[1] then mine = true end "
                    + "else redis.call('hdel', KEYS[1], all[i]) end end "
                    + "if live >= tonumber(ARGV[3]) and not mine then return 0 end "
                    + "redis.call('hset', KEYS[1], ARGV[1], now + tonumber(ARGV[2])) "
                    + "if redis.call('pttl', KEYS[1]) < tonumber(ARGV[2]) then redis.call('pexpire', KEYS[1], ARGV[2]) end return 1",
            Long.class);

    private static final RedisScript<String> RANK_ADD = new DefaultRedisScript<>(
            "local s = redis.call('zincrby', KEYS[1], ARGV[2], ARGV[1]) "
                    + "local n = redis.call('zcard', KEYS[1]) local keep = tonumber(ARGV[3]) "
                    + "if n > keep then redis.call('zremrangebyrank', KEYS[1], 0, n - keep - 1) end "
                    + "redis.call('pexpire', KEYS[1], ARGV[4]) return tostring(s)",
            String.class);
    private static final RedisScript<Long> UNIQUE_ADD = new DefaultRedisScript<>(
            "local added = redis.call('pfadd', KEYS[1], ARGV[1]) redis.call('pexpire', KEYS[1], ARGV[2]) return added",
            Long.class);

    private static final RedisScript<String> STREAM_ADD = new DefaultRedisScript<>(
            "return redis.call('xadd', KEYS[1], 'MAXLEN', '~', ARGV[2], '*', 'v', ARGV[1])", String.class);
    @SuppressWarnings("rawtypes")
    private static final RedisScript<List> STREAM_READ = new DefaultRedisScript<>(
            "local made = redis.pcall('xgroup', 'create', KEYS[1], ARGV[1], '$', 'MKSTREAM') "
                    + "local r = redis.call('xreadgroup', 'GROUP', ARGV[1], ARGV[2], 'COUNT', ARGV[3], 'STREAMS', KEYS[1], '>') "
                    + "if not r then return {} end return r[1][2]", List.class);
    @SuppressWarnings("rawtypes")
    private static final RedisScript<List> STREAM_CLAIM = new DefaultRedisScript<>(
            "if redis.call('exists', KEYS[1]) == 0 then return {} end "
                    + "local ok, r = pcall(redis.call, 'xautoclaim', KEYS[1], ARGV[1], ARGV[2], ARGV[3], '0-0', 'COUNT', ARGV[4]) "
                    + "if not ok then return {} end return r[2]", List.class);
    @SuppressWarnings("rawtypes")
    private static final RedisScript<List> STREAM_RANGE = new DefaultRedisScript<>(
            "return redis.call('xrange', KEYS[1], ARGV[1], '+', 'COUNT', ARGV[2])", List.class);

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
    public @Nullable String getAndDelete(String key) {
        return redis.opsForValue().getAndDelete(prefix + key);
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
    public boolean permitTake(String key, String holder, Duration lease, int max) {
        Long taken = redis.execute(PERMIT_TAKE, List.of(prefix + key), holder, Long.toString(positive(lease).toMillis()), Integer.toString(max));
        return taken != null && taken == 1;
    }

    @Override
    public boolean entryDelete(String key, String entry) {
        return redis.opsForHash().delete(prefix + key, entry) > 0;
    }

    @Override
    public String streamAdd(String key, String value, long maxLength) {
        return redis.execute(STREAM_ADD, List.of(prefix + key), value, Long.toString(Math.max(1, maxLength)));
    }

    @Override
    public List<com.baobab.core.shared.StreamEntry> streamRead(String key, String group, String consumer, int count) {
        return entries(redis.execute(STREAM_READ, List.of(prefix + key), group, consumer, Integer.toString(Math.max(1, count))));
    }

    @Override
    public List<com.baobab.core.shared.StreamEntry> streamClaim(String key, String group, String consumer, Duration idle, int count) {
        return entries(redis.execute(STREAM_CLAIM, List.of(prefix + key), group, consumer, Long.toString(Math.max(0, idle.toMillis())),
                Integer.toString(Math.max(1, count))));
    }

    @Override
    public void streamAck(String key, String group, List<String> ids) {
        if (!ids.isEmpty()) redis.opsForStream().acknowledge(prefix + key, group, ids.toArray(String[]::new));
    }

    @Override
    public List<com.baobab.core.shared.StreamEntry> streamRange(String key, @Nullable String after, int count) {
        return entries(redis.execute(STREAM_RANGE, List.of(prefix + key), after == null ? "-" : "(" + after, Integer.toString(Math.max(1, count))));
    }

    /** Stream replies are lists of [id, [field, value, ...]]; the value is under field "v". */
    private static List<com.baobab.core.shared.StreamEntry> entries(@Nullable List<?> reply) {
        if (reply == null) return List.of();
        List<com.baobab.core.shared.StreamEntry> found = new ArrayList<>(reply.size());
        for (Object item : reply) {
            if (!(item instanceof List<?> entry) || entry.size() < 2 || !(entry.get(1) instanceof List<?> fields)) continue;
            for (int i = 0; i + 1 < fields.size(); i += 2) {
                if ("v".equals(String.valueOf(fields.get(i)))) {
                    found.add(new com.baobab.core.shared.StreamEntry(String.valueOf(entry.get(0)), String.valueOf(fields.get(i + 1))));
                }
            }
        }
        return found;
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

    @Override
    public double rankAdd(String key, String member, double delta, int keep, java.time.Duration ttl) {
        String score = redis.execute(RANK_ADD, List.of(prefix + key), member, Double.toString(delta), Integer.toString(keep),
                Long.toString(positive(ttl).toMillis()));
        return score == null ? delta : Double.parseDouble(score);
    }

    @Override
    public List<com.baobab.core.shared.Ranked> rankTop(String key, int count) {
        var found = redis.opsForZSet().reverseRangeWithScores(prefix + key, 0, count - 1L);
        if (found == null) return List.of();
        return found.stream().map(tuple -> new com.baobab.core.shared.Ranked(tuple.getValue(),
                tuple.getScore() == null ? 0 : tuple.getScore())).toList();
    }

    @Override
    public Double rankScore(String key, String member) {
        return redis.opsForZSet().score(prefix + key, member);
    }

    @Override
    public boolean rankRemove(String key, String member) {
        Long removed = redis.opsForZSet().remove(prefix + key, member);
        return removed != null && removed > 0;
    }

    @Override
    public boolean uniqueAdd(String key, String member, java.time.Duration ttl) {
        Long added = redis.execute(UNIQUE_ADD, List.of(prefix + key), member, Long.toString(positive(ttl).toMillis()));
        return added != null && added > 0;
    }

    @Override
    public long uniqueCount(List<String> keys) {
        if (keys.isEmpty()) return 0;
        Long count = redis.opsForHyperLogLog().size(keys.stream().map(key -> prefix + key).toArray(String[]::new));
        return count == null ? 0 : count;
    }
}
