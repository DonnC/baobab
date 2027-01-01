package com.baobab.core.redis;

/** Hands out {@link BaobabRedis} for an app. Reached through {@code Baobab.redis(app)}. */
public interface BaobabRedisApps {

    /** Direct Redis in this app's own key space (the app's name: letters, digits, {@code . _ -}). */
    BaobabRedis app(String app);
}
