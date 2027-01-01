package com.baobab.server.shared;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.connection.RedisSentinelConfiguration;
import org.springframework.util.unit.DataSize;

/** The addresses BAOBAB_REDIS_URL takes: one Redis, or Redis Sentinel naming the primary and the sentinels to ask. */
class RedisAddressTest {
    private static BaobabRedisProperties at(String url) {
        return new BaobabRedisProperties(true, url, "baobab", Duration.ofSeconds(2), DataSize.ofMegabytes(1), Duration.ofDays(7), 100);
    }

    @Test
    void oneRedis() {
        var factory = new BaobabSharedStoreConfiguration.WithRedis().baobabRedisConnectionFactory(at("redis://redis1.internal:6379/2"));
        assertThat(factory.getSentinelConfiguration()).isNull();
        assertThat(factory.getHostName()).isEqualTo("redis1.internal");
        assertThat(factory.getDatabase()).isEqualTo(2);
    }

    @Test
    void sentinelsFindThePrimary() {
        var factory = new BaobabSharedStoreConfiguration.WithRedis()
                .baobabRedisConnectionFactory(at("redis-sentinel://sentinel1.internal:26379,sentinel2.internal:26379,sentinel3.internal:26379/0#baobab"));
        RedisSentinelConfiguration sentinel = factory.getSentinelConfiguration();
        assertThat(sentinel).isNotNull();
        assertThat(sentinel.getMaster().getName()).isEqualTo("baobab");
        assertThat(sentinel.getSentinels()).hasSize(3);
    }
}
