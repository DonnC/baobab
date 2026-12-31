package com.baobab.server.shared;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.util.unit.DataSize;

/**
 * Redis beside the database: what every server of the site shares. {@code enabled=false} keeps those parts in this
 * server's memory, for a single local server only.
 *
 * @param url          {@code redis://[user:password@]host:port[/database]}, {@code rediss://} for TLS, or
 *                     {@code redis-sentinel://host:port,host:port[/database]#name} for Redis Sentinel
 * @param keyPrefix    put in front of every key, so several sites can share one Redis
 * @param timeout      longest wait for one Redis command
 * @param maxValueSize largest value kept; larger ones are not kept
 * @param maxTtl       longest expiry; longer ones are shortened
 * @param memoryMaxEntries values kept in memory when Redis is off
 */
@ConfigurationProperties(prefix = "baobab.redis")
public record BaobabRedisProperties(
        @DefaultValue("true") boolean enabled,
        @DefaultValue("redis://127.0.0.1:6379") String url,
        @DefaultValue("baobab") String keyPrefix,
        @DefaultValue("2s") Duration timeout,
        @DefaultValue("1MB") DataSize maxValueSize,
        @DefaultValue("7d") Duration maxTtl,
        @DefaultValue("100000") int memoryMaxEntries) {

    public BaobabRedisProperties {
        if (keyPrefix == null || !keyPrefix.matches("[A-Za-z0-9._-]{1,50}")) {
            throw new IllegalArgumentException("baobab.redis.key-prefix may only use letters, digits, dots, dashes and underscores.");
        }
        if (!timeout.isPositive() || maxValueSize.toBytes() < 1 || !maxTtl.isPositive() || memoryMaxEntries < 1) {
            throw new IllegalArgumentException("baobab.redis needs a positive timeout, value size, expiry and memory size.");
        }
    }
}
