package com.baobab.core.redis;

import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * Direct Redis for what the framework's shared parts do not cover, kept in an app's own key space. Reached through
 * {@code Baobab.redis(app)}. Every key you name is placed under {@code <workspace>:app:<app>:} (or
 * {@code site:app:<app>:} with {@link #siteWide()}), after the site's key prefix, so apps and workspaces never collide with each other or with the
 * framework.
 *
 * <pre>{@code
 * BaobabRedis redis = Baobab.redis("loan");
 * redis.command("HINCRBY", "branch-totals", "harare", "1250");   // a hash per workspace
 * redis.command("EXPIRE", "branch-totals", "86400");
 * Object totals = redis.command("HGETALL", "branch-totals");    // a list: field, value, field, value
 * Object moved = redis.script(
 *     "if redis.call('get', KEYS[1]) == ARGV[1] then return redis.call('set', KEYS[1], ARGV[2]) end return false",
 *     List.of("stage"), List.of("draft", "sent"));
 * }</pre>
 *
 * <p>{@link #command} accepts commands that work on one key, and refuses the rest (such as {@code KEYS},
 * {@code FLUSHDB}, {@code RENAME} or {@code SUNIONSTORE}), which could reach outside the app's space. A
 * {@link #script} receives its {@code KEYS} already placed in the app's space and must touch only those. This keeps
 * apps from colliding by mistake; it is not a security boundary, as app code runs inside the server.
 *
 * <p>Results come back as Redis gives them: {@code Long} for numbers, {@code String} for text, {@code List} for
 * several, {@code null} for nothing. Needs Redis ({@code baobab.redis.url}); without it every call throws
 * {@code BaobabConfigurationException}. Prefer the framework's shared parts (caches, locks, counters, rankings,
 * ephemeral values, streams) where they fit: they also work without Redis in tests.
 */
public interface BaobabRedis {

    /** This app's keys for the whole site rather than one workspace. */
    BaobabRedis siteWide();

    /** This app's keys in one workspace, for code that runs outside it. */
    BaobabRedis inWorkspace(String workspace);

    /** The full Redis key a name becomes, for logs and tools. */
    String key(String name);

    /** Runs one command on one key of this app, with its other arguments: {@code command("SADD", "tags", "a", "b")}. */
    @Nullable Object command(String command, String key, String... arguments);

    /** Runs a Lua script; {@code keys} are names in this app's space, given to the script as {@code KEYS}. */
    @Nullable Object script(String lua, List<String> keys, List<String> arguments);

    /**
     * Up to {@code limit} (1 to 500) of this app's keys in this scope: their names as you gave them, their Redis type
     * and the milliseconds left before they expire (-1 for none). Never their values. Read with a bounded SCAN, so it
     * is safe on a large Redis, but it is a tool for looking, not for code paths that run on every request.
     */
    List<KeyInfo> keys(int limit);

    /** One key of an app: {@code name} as the app gave it, {@code type} such as "hash" or "string". */
    record KeyInfo(String name, String type, long millisLeft) { }

    /** Whether Redis is configured, so calls can be made. */
    boolean available();
}
