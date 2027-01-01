package com.baobab.server.shared;

import com.baobab.core.exception.BaobabConfigurationException;
import com.baobab.core.exception.BaobabValidationException;
import com.baobab.core.redis.BaobabRedis;
import com.baobab.core.security.TenantContext;
import com.baobab.core.security.TenantExecution;
import com.baobab.core.shared.SharedKeys;
import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.springframework.data.redis.connection.DataType;
import org.springframework.data.redis.core.RedisCallback;
import org.springframework.data.redis.core.ScanOptions;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.data.redis.core.script.RedisScript;

/** {@link BaobabRedis} for one app: keys under {@code <prefix>:app:<app>:<scope>:}. Redis replies come back wrapped in a list, so every type survives. */
final class ScopedRedis implements BaobabRedis {
    /** Commands whose only key is their first argument. */
    static final Set<String> ONE_KEY_COMMANDS = Set.of(
            "GET", "SET", "SETNX", "SETEX", "PSETEX", "GETDEL", "GETEX", "GETSET", "MGET", "INCR", "INCRBY", "INCRBYFLOAT",
            "DECR", "DECRBY", "APPEND", "STRLEN", "GETRANGE", "SETRANGE", "DEL", "UNLINK", "EXISTS", "TYPE", "EXPIRE",
            "PEXPIRE", "EXPIREAT", "PEXPIREAT", "EXPIRETIME", "TTL", "PTTL", "PERSIST", "TOUCH",
            "HGET", "HSET", "HSETNX", "HMGET", "HMSET", "HDEL", "HGETALL", "HKEYS", "HVALS", "HLEN", "HEXISTS", "HSTRLEN",
            "HINCRBY", "HINCRBYFLOAT", "HSCAN", "HRANDFIELD", "HEXPIRE", "HPEXPIRE", "HTTL", "HPTTL", "HPERSIST", "HGETDEL",
            "HGETEX", "HSETEX",
            "LPUSH", "RPUSH", "LPUSHX", "RPUSHX", "LPOP", "RPOP", "LRANGE", "LLEN", "LINDEX", "LSET", "LREM", "LTRIM",
            "LINSERT", "LPOS",
            "SADD", "SREM", "SMEMBERS", "SISMEMBER", "SMISMEMBER", "SCARD", "SPOP", "SRANDMEMBER", "SSCAN",
            "ZADD", "ZINCRBY", "ZREM", "ZRANGE", "ZREVRANGE", "ZRANGEBYSCORE", "ZREVRANGEBYSCORE", "ZRANGEBYLEX",
            "ZSCORE", "ZMSCORE", "ZRANK", "ZREVRANK", "ZCARD", "ZCOUNT", "ZLEXCOUNT", "ZREMRANGEBYRANK", "ZREMRANGEBYSCORE",
            "ZREMRANGEBYLEX", "ZPOPMIN", "ZPOPMAX", "ZRANDMEMBER", "ZSCAN",
            "PFADD", "PFCOUNT", "SETBIT", "GETBIT", "BITCOUNT", "BITPOS", "BITFIELD",
            "XADD", "XLEN", "XRANGE", "XREVRANGE", "XTRIM", "XDEL",
            "GEOADD", "GEOPOS", "GEODIST", "GEOSEARCH", "GEOHASH",
            "JSON.GET", "JSON.SET", "JSON.DEL", "JSON.MGET", "JSON.TYPE", "JSON.NUMINCRBY", "JSON.STRAPPEND", "JSON.STRLEN",
            "JSON.ARRAPPEND", "JSON.ARRINSERT", "JSON.ARRLEN", "JSON.ARRPOP", "JSON.ARRTRIM", "JSON.OBJKEYS", "JSON.OBJLEN",
            "JSON.CLEAR", "JSON.TOGGLE", "JSON.MERGE");
    /** Of the above, those that take more than one key; scoped here as a single key only. */
    private static final Set<String> SINGLE_KEY_ONLY = Set.of("MGET", "DEL", "UNLINK", "EXISTS", "TOUCH", "PFCOUNT", "JSON.MGET");
    private static final int MAX_ARGUMENTS = 1_000;
    private static final int MAX_KEYS = 100;
    @SuppressWarnings("rawtypes")
    private static final RedisScript<List> COMMAND = new DefaultRedisScript<>(
            "return {redis.call(ARGV[1], KEYS[1], unpack(ARGV, 2))}", List.class);

    private final @Nullable StringRedisTemplate redis;
    private final String prefix;
    private final String app;
    private final @Nullable String fixedScope;
    @SuppressWarnings("rawtypes")
    private final Cache<String, RedisScript<List>> scripts;

    @SuppressWarnings("rawtypes")
    ScopedRedis(@Nullable StringRedisTemplate redis, String prefix, String app, @Nullable String fixedScope,
                Cache<String, RedisScript<List>> scripts) {
        this.redis = redis;
        this.prefix = prefix;
        this.app = SharedKeys.checked(app, "app name");
        this.fixedScope = fixedScope;
        this.scripts = scripts;
    }

    @SuppressWarnings("rawtypes")
    static Cache<String, RedisScript<List>> scriptCache() {
        return Caffeine.newBuilder().maximumSize(500).build();
    }

    @Override
    public BaobabRedis siteWide() {
        return new ScopedRedis(redis, prefix, app, SharedKeys.SITE, scripts);
    }

    @Override
    public BaobabRedis inWorkspace(String workspace) {
        if (workspace == null || workspace.isBlank()) throw new BaobabValidationException("A workspace is required.");
        return new ScopedRedis(redis, prefix, app, workspace, scripts);
    }

    @Override
    public String key(String name) {
        String scope = fixedScope != null ? fixedScope
                : TenantContext.current().map(TenantExecution::tenantId).orElse(SharedKeys.SITE);
        return prefix + SharedKeys.of(scope, "app", app, checkedName(name));
    }

    @Override
    public @Nullable Object command(String command, String key, String... arguments) {
        String name = command == null ? "" : command.trim().toUpperCase(Locale.ROOT);
        if (!ONE_KEY_COMMANDS.contains(name)) {
            throw new BaobabValidationException("Baobab.redis() runs commands that work on one key; " + command
                    + " is not one of them. Use a script for anything else.");
        }
        if (arguments.length > MAX_ARGUMENTS) throw new BaobabValidationException("At most " + MAX_ARGUMENTS + " arguments.");
        if (SINGLE_KEY_ONLY.contains(name) && arguments.length > 0 && !name.startsWith("JSON.")) {
            throw new BaobabValidationException(name + " takes one key here; call it once per key.");
        }
        List<String> argv = new ArrayList<>(arguments.length + 1);
        argv.add(name);
        for (String argument : arguments) argv.add(argument == null ? "" : argument);
        return first(template().execute(COMMAND, List.of(key(key)), argv.toArray()));
    }

    @Override
    @SuppressWarnings("rawtypes")
    public @Nullable Object script(String lua, List<String> keys, List<String> arguments) {
        if (lua == null || lua.isBlank()) throw new BaobabValidationException("A script is required.");
        if (keys.size() > MAX_KEYS || arguments.size() > MAX_ARGUMENTS) {
            throw new BaobabValidationException("A script takes at most " + MAX_KEYS + " keys and " + MAX_ARGUMENTS + " arguments.");
        }
        RedisScript<List> script = scripts.get(lua, body ->
                new DefaultRedisScript<>("local function run() " + body + "\nend\nreturn {run()}", List.class));
        List<String> scoped = keys.stream().map(this::key).toList();
        return first(template().execute(script, scoped, arguments.toArray()));
    }

    @Override
    public boolean available() {
        return redis != null;
    }

    @Override
    public List<KeyInfo> keys(int limit) {
        if (limit < 1 || limit > 500) throw new BaobabValidationException("Ask for 1 to 500 keys.");
        StringRedisTemplate template = template();
        String base = key("_");
        base = base.substring(0, base.length() - 1);
        List<String> found = new ArrayList<>();
        var options = ScanOptions.scanOptions().match(glob(base) + "*").count(200).build();
        try (var cursor = template.scan(options)) {
            while (cursor.hasNext() && found.size() < limit) found.add(cursor.next());
        }
        if (found.isEmpty()) return List.of();
        List<Object> replies = template.executePipelined((RedisCallback<Object>) connection -> {
            var keys = connection.keyCommands();
            for (String key : found) {
                byte[] raw = key.getBytes(StandardCharsets.UTF_8);
                keys.type(raw);
                keys.pTtl(raw);
            }
            return null;
        });
        List<KeyInfo> out = new ArrayList<>(found.size());
        for (int i = 0; i < found.size(); i++) {
            Object type = replies.get(2 * i);
            Object left = replies.get(2 * i + 1);
            String typeName = type instanceof DataType data ? data.code() : String.valueOf(type);
            long millis = left instanceof Number number ? number.longValue() : -1;
            out.add(new KeyInfo(found.get(i).substring(base.length()), typeName, millis < 0 ? -1 : millis));
        }
        out.sort(Comparator.comparing(KeyInfo::name));
        return out;
    }

    private static String glob(String text) {
        StringBuilder out = new StringBuilder(text.length());
        for (char c : text.toCharArray()) {
            if (c == '*' || c == '?' || c == '[' || c == ']' || c == '\\') out.append('\\');
            out.append(c);
        }
        return out.toString();
    }

    private StringRedisTemplate template() {
        if (redis == null) {
            throw new BaobabConfigurationException("Baobab.redis() needs Redis: set baobab.redis.url (BAOBAB_REDIS_URL).");
        }
        return redis;
    }

    private static @Nullable Object first(@Nullable List<?> reply) {
        return reply == null || reply.isEmpty() ? null : reply.get(0);
    }

    private static String checkedName(String name) {
        if (name == null || name.isBlank() || name.length() > 200 || name.chars().anyMatch(c -> c < 0x21 || c == 0x7f)) {
            throw new BaobabValidationException("A Redis key name is 1 to 200 characters without spaces.");
        }
        return name;
    }
}
