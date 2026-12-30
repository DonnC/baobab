package com.baobab.server.shared;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.baobab.core.cache.BaobabSharedCaches;
import com.baobab.core.exception.BaobabConfigurationException;
import com.baobab.core.lock.BaobabLock;
import com.baobab.core.lock.BaobabLocks;
import com.baobab.core.security.TenantContext;
import com.baobab.core.security.TenantExecution;
import com.baobab.core.shared.BaobabSharedStore;
import com.baobab.core.shared.MemorySharedStore;
import com.baobab.core.shared.SharedLimits;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.util.unit.DataSize;

/**
 * The same behaviour from both stores. Redis runs when {@code BAOBAB_REDIS_TEST_URL} names a throwaway Redis, such as
 * {@code docker run -d --rm -p 56379:6379 redis:8.10.3} with {@code BAOBAB_REDIS_TEST_URL=redis://127.0.0.1:56379}.
 */
class SharedStoreContractTest {

    private static final String REDIS_URL = System.getenv("BAOBAB_REDIS_TEST_URL");
    private static LettuceConnectionFactory connections;

    static Stream<BaobabSharedStore> stores() {
        List<BaobabSharedStore> stores = new ArrayList<>(List.of(new MemorySharedStore(10_000)));
        if (REDIS_URL != null && !REDIS_URL.isBlank()) {
            if (connections == null) {
                connections = new BaobabSharedStoreConfiguration.WithRedis().baobabRedisConnectionFactory(properties(REDIS_URL));
                connections.afterPropertiesSet();
                connections.start();
            }
            // A fresh prefix per run, so the test never touches anything else in that Redis.
            stores.add(new RedisSharedStore(new StringRedisTemplate(connections), "test-" + UUID.randomUUID()));
        }
        return stores.stream();
    }

    @AfterAll
    static void close() {
        if (connections != null) connections.destroy();
    }

    @AfterEach
    void leave() {
        TenantContext.clear();
    }

    @ParameterizedTest
    @MethodSource("stores")
    void valuesExpireAndCompareAndChangeIsOneStep(BaobabSharedStore store) throws Exception {
        store.set("a", "1", Duration.ofMillis(150));
        assertThat(store.get("a")).isEqualTo("1");
        assertThat(store.setIfAbsent("a", "2", Duration.ofSeconds(5))).isFalse();
        Thread.sleep(250);
        assertThat(store.get("a")).isNull();
        assertThat(store.setIfAbsent("a", "2", Duration.ofSeconds(5))).isTrue();
        assertThat(store.deleteIfEquals("a", "1")).isFalse();
        assertThat(store.expireIfEquals("a", "1", Duration.ofSeconds(5))).isFalse();
        assertThat(store.expireIfEquals("a", "2", Duration.ofMillis(150))).isTrue();
        Thread.sleep(250);
        assertThat(store.get("a")).isNull();
        store.set("b", "x", Duration.ofSeconds(5));
        assertThat(store.deleteIfEquals("b", "x")).isTrue();
        assertThat(store.delete("b")).isFalse();
    }

    @ParameterizedTest
    @MethodSource("stores")
    void deleteByPrefixWalksManyKeysAndTreatsGlobCharactersAsText(BaobabSharedStore store) {
        for (int i = 0; i < 1_234; i++) store.set("w1:cache:c:" + i, "v", Duration.ofMinutes(1));
        store.set("w1:cache:c*x:1", "keep", Duration.ofMinutes(1));
        store.set("w1:cache:cc:1", "keep", Duration.ofMinutes(1));
        assertThat(store.deleteByPrefix("w1:cache:c:")).isEqualTo(1_234);
        assertThat(store.get("w1:cache:c*x:1")).isEqualTo("keep");
        assertThat(store.get("w1:cache:cc:1")).isEqualTo("keep");
        assertThat(store.deleteByPrefix("w1:cache:c*")).isEqualTo(1);
        assertThat(store.get("w1:cache:cc:1")).isEqualTo("keep");
    }

    @ParameterizedTest
    @MethodSource("stores")
    void cacheComputesOnceAcrossCallersAndLocksExcludeEachOther(BaobabSharedStore store) throws Exception {
        SharedLimits limits = new SharedLimits(10_000, Duration.ofHours(1));
        BaobabSharedCaches caches = new BaobabSharedCaches(store, limits);
        BaobabLocks locks = new BaobabLocks(store, limits);
        AtomicInteger computed = new AtomicInteger();
        CountDownLatch start = new CountDownLatch(1);
        List<Future<Integer>> answers = new ArrayList<>();
        try (ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor()) {
            for (int i = 0; i < 30; i++) {
                answers.add(pool.submit(() -> {
                    TenantContext.setCurrent(new TenantExecution("alpha", "u1", Set.of(), false));
                    start.await();
                    return caches.named("rates").get("USD", Integer.class, Duration.ofMinutes(1), () -> {
                        computed.incrementAndGet();
                        pause(200);
                        return 42;
                    });
                }));
            }
            start.countDown();
            for (Future<Integer> answer : answers) assertThat(answer.get()).isEqualTo(42);
        }
        assertThat(computed).hasValue(1);

        TenantContext.setCurrent(new TenantExecution("alpha", "u1", Set.of(), false));
        try (BaobabLock lock = locks.tryAcquire("stock.1", Duration.ofSeconds(5)).orElseThrow()) {
            assertThat(locks.tryAcquire("stock.1", Duration.ofSeconds(5))).isEmpty();
            assertThat(lock.renew()).isTrue();
        }
        assertThat(locks.withLock("stock.1", Duration.ofMillis(200), () -> {
            pause(600);
            return locks.tryAcquire("stock.1", Duration.ofSeconds(1)).isEmpty();
        })).contains(true);
        assertThat(locks.once("sweep", Duration.ofMinutes(1), () -> { })).isTrue();
        assertThat(locks.once("sweep", Duration.ofMinutes(1), () -> { })).isFalse();
    }

    @Test
    void aServerSetToUseRedisRefusesToStartWithoutIt() {
        BaobabSharedStoreConfiguration.WithRedis config = new BaobabSharedStoreConfiguration.WithRedis();
        BaobabRedisProperties properties = properties("redis://:secret@127.0.0.1:1");
        LettuceConnectionFactory unreachable = config.baobabRedisConnectionFactory(properties);
        unreachable.afterPropertiesSet();
        unreachable.start();
        try {
            assertThatThrownBy(() -> config.baobabSharedStore(new StringRedisTemplate(unreachable), unreachable, properties))
                    .isInstanceOf(BaobabConfigurationException.class)
                    .hasMessageContaining("Redis is not reachable at redis://***@127.0.0.1:1")
                    .hasMessageContaining("BAOBAB_REDIS_ENABLED=false")
                    .hasMessageNotContaining("secret");
        } finally {
            unreachable.destroy();
        }
        assertThatThrownBy(() -> config.baobabRedisConnectionFactory(properties("not a url")))
                .isInstanceOf(BaobabConfigurationException.class);
    }

    @Test
    void aRefusedSignInIsToldApartFromAMissingRedis() {
        assertThat(BaobabSharedStoreConfiguration.refusedSignIn(new RuntimeException("wrap",
                new IllegalStateException("NOAUTH HELLO must be called with the client already authenticated")))).isTrue();
        assertThat(BaobabSharedStoreConfiguration.refusedSignIn(new RuntimeException("WRONGPASS invalid username-password"))).isTrue();
        assertThat(BaobabSharedStoreConfiguration.refusedSignIn(new RuntimeException("Connection refused"))).isFalse();
    }

    private static BaobabRedisProperties properties(String url) {
        return new BaobabRedisProperties(true, url, "baobab", Duration.ofSeconds(2), DataSize.ofMegabytes(1),
                Duration.ofDays(7), 100_000);
    }

    private static void pause(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
