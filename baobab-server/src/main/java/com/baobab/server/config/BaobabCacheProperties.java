package com.baobab.server.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.util.unit.DataSize;

import java.time.Duration;

/** Limits for each cache kept in memory. {@code maxSize} counts stored text and bytes. */
@ConfigurationProperties(prefix = "baobab.cache")
public record BaobabCacheProperties(
        @DefaultValue("10000") int maxEntries,
        @DefaultValue("64MB") DataSize maxSize,
        @DefaultValue("5m") Duration ttl) {

    public BaobabCacheProperties {
        if (maxEntries < 1 || maxSize.toBytes() < maxEntries || !ttl.isPositive()) {
            throw new IllegalArgumentException(
                    "baobab.cache needs at least one entry, at least one byte for each entry, and a time to live.");
        }
    }
}
