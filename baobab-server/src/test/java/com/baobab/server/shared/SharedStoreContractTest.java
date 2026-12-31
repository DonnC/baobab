package com.baobab.server.shared;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.baobab.core.cache.BaobabSharedCaches;
import com.baobab.core.exception.BaobabConfigurationException;
import com.baobab.core.lock.BaobabLock;
import com.baobab.core.lock.BaobabLocks;
import com.baobab.core.security.TenantContext;
import com.baobab.core.exception.BaobabValidationException;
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

    /** A clock the test moves. */
    static final class MovableClock extends java.time.Clock {
        volatile long millis;
        MovableClock(long millis) { this.millis = millis; }
        @Override public java.time.ZoneId getZone() { return java.time.ZoneOffset.UTC; }
        @Override public java.time.Clock withZone(java.time.ZoneId zone) { return this; }
        @Override public java.time.Instant instant() { return java.time.Instant.ofEpochMilli(millis); }
        @Override public long millis() { return millis; }
    }

    @ParameterizedTest
    @MethodSource("stores")
    void aRateSlidesItsWindowAndRefusedHitsAreNotCounted(BaobabSharedStore store) {
        long hour = 3_600_000;
        MovableClock clock = new MovableClock(1000 * hour);   // the start of a window
        com.baobab.core.limit.BaobabLimit quotes = new com.baobab.core.limit.BaobabLimits(store, clock)
                .rate("test.quotes", 3, java.time.Duration.ofHours(1));
        for (int i = 0; i < 3; i++) assertThat(quotes.hit("customer-1").allowed()).isTrue();
        com.baobab.core.limit.LimitResult refused = quotes.hit("customer-1");
        assertThat(refused.allowed()).isFalse();
        assertThat(refused.remaining()).isZero();
        assertThat(refused.retryAfter()).isPositive();
        assertThat(quotes.hit("customer-2").allowed()).as("each subject on its own").isTrue();

        clock.millis += hour + hour / 2;   // half way through the next window: the last one counts as 1.5
        assertThat(quotes.hit("customer-1").allowed()).isTrue();            // 1.5 + 1
        assertThat(quotes.hit("customer-1").allowed()).as("1.5 + 2 > 3").isFalse();
        assertThat(quotes.peek("customer-1").remaining()).isZero();

        clock.millis += hour / 2;   // the start of the window after: the half window before counts whole, 1 hit (not 2)
        assertThat(quotes.hit("customer-1", 2).allowed()).as("refused hits were not counted").isTrue();
        assertThat(quotes.hit("customer-1").allowed()).isFalse();
        quotes.reset("customer-1");
        assertThat(quotes.peek("customer-1").remaining()).isEqualTo(3);
    }

    @ParameterizedTest
    @MethodSource("stores")
    void manyCallersAtOnceGetExactlyTheLimit(BaobabSharedStore store) throws Exception {
        com.baobab.core.limit.BaobabLimit limit = new com.baobab.core.limit.BaobabLimits(store)
                .rate("test.race", 10, java.time.Duration.ofMinutes(5));
        java.util.concurrent.atomic.AtomicInteger allowed = new java.util.concurrent.atomic.AtomicInteger();
        java.util.concurrent.CountDownLatch start = new java.util.concurrent.CountDownLatch(1);
        try (var threads = java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor()) {
            for (int i = 0; i < 50; i++) threads.submit(() -> {
                start.await();
                if (limit.hit("shared").allowed()) allowed.incrementAndGet();
                return null;
            });
            start.countDown();
        }
        assertThat(allowed.get()).isEqualTo(10);
    }

    @ParameterizedTest
    @MethodSource("stores")
    void attemptsLockFromTheFirstTryAndKeepWorkspacesApart(BaobabSharedStore store) throws Exception {
        com.baobab.core.limit.BaobabLimits limits = new com.baobab.core.limit.BaobabLimits(store);
        com.baobab.core.limit.BaobabLimit pins = limits.attempts("test.pins", 2, java.time.Duration.ofMillis(400));
        TenantContext.setCurrent(TenantContext.system("alpha"));
        assertThat(pins.hit("card-1").allowed()).isTrue();
        assertThat(pins.reached("card-1")).isFalse();
        assertThat(pins.hit("card-1").allowed()).isTrue();
        com.baobab.core.limit.LimitResult locked = pins.hit("card-1");
        assertThat(locked.allowed()).isFalse();
        assertThat(locked.retryAfter()).isPositive().isLessThanOrEqualTo(java.time.Duration.ofMillis(400));
        assertThat(pins.reached("card-1")).isTrue();
        assertThatThrownBy(() -> pins.require("card-1")).isInstanceOf(com.baobab.core.exception.BaobabLimitReachedException.class)
                .hasMessageContaining("Wait");

        TenantContext.setCurrent(TenantContext.system("beta"));
        assertThat(pins.hit("card-1").allowed()).as("another workspace counts apart").isTrue();
        assertThat(pins.siteWide().hit("card-1").allowed()).isTrue();

        TenantContext.setCurrent(TenantContext.system("alpha"));
        pause(450);
        assertThat(pins.hit("card-1").allowed()).as("the window ended").isTrue();
        pins.reset("card-1");
        assertThat(pins.peek("card-1").remaining()).isEqualTo(2);
        assertThatThrownBy(() -> pins.hit("card-1", 3)).isInstanceOf(BaobabValidationException.class);
        assertThatThrownBy(() -> limits.rate("bad name", 1, java.time.Duration.ofSeconds(1))).isInstanceOf(BaobabValidationException.class);
    }

    @ParameterizedTest
    @MethodSource("stores")
    void ephemeralTokensAreUsedOnceAndNamedValuesLapse(BaobabSharedStore store) throws Exception {
        String name = "test.eph-" + UUID.randomUUID().toString().substring(0, 8);
        var ephemeral = new com.baobab.core.ephemeral.BaobabEphemeral(store);
        TenantContext.setCurrent(TenantContext.system("alpha"));
        var links = ephemeral.named(name).keptFor(Duration.ofSeconds(1));
        String token = links.issue("offer-17");
        assertThat(token).matches("[A-Za-z0-9_-]{43}");
        assertThat(store.get("alpha:ephemeral:" + name + ":token." + token)).as("the token itself is never a key").isNull();
        assertThat(links.peek(token)).contains("offer-17");
        // Twenty takes at once, as from twenty servers: exactly one gets the value.
        var alphaLinks = links.inWorkspace("alpha");
        var got = new java.util.concurrent.atomic.AtomicInteger();
        try (var pool = java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor()) {
            for (int i = 0; i < 20; i++) pool.submit(() -> { if (alphaLinks.take(token).isPresent()) got.incrementAndGet(); });
        }
        assertThat(got.get()).isEqualTo(1);
        assertThat(links.take("not-a-token")).isEmpty();

        links.put("wizard.tendai", "{\"step\":2}");
        assertThat(links.putIfAbsent("wizard.tendai", "other")).isFalse();
        assertThat(links.removeIfEquals("wizard.tendai", "other")).isFalse();
        assertThat(links.get("wizard.tendai")).contains("{\"step\":2}");
        TenantContext.setCurrent(TenantContext.system("beta"));
        assertThat(ephemeral.named(name).get("wizard.tendai")).as("each workspace has its own").isEmpty();
        assertThat(ephemeral.named(name).inWorkspace("alpha").get("wizard.tendai")).isPresent();
        pause(1_200);
        assertThat(ephemeral.named(name).inWorkspace("alpha").get("wizard.tendai")).as("gone when its time is up").isEmpty();
        assertThatThrownBy(() -> links.put("has space", "x")).isInstanceOf(com.baobab.core.exception.BaobabValidationException.class);
        assertThatThrownBy(() -> links.put("big", "x".repeat(70_000))).isInstanceOf(com.baobab.core.exception.BaobabValidationException.class);
    }

    @ParameterizedTest
    @MethodSource("stores")
    void aCodeWorksOnceAndFiveWrongTriesEndIt(BaobabSharedStore store) {
        var codes = new com.baobab.core.ephemeral.BaobabEphemeral(store).named("test.codes." + java.util.UUID.randomUUID());
        String code = codes.issueCode("Ann@Example.com");
        assertThat(code).hasSize(6).containsOnlyDigits();
        assertThat(codes.checkCode("ann@example.com", "x" + code)).isFalse();
        assertThat(codes.checkCode("ann@example.com", code)).isTrue();
        assertThat(codes.checkCode("ann@example.com", code)).isFalse();

        String next = codes.issueCode("ann@example.com", 4);
        String wrong = next.equals("0000") ? "1111" : "0000";
        for (int i = 0; i < com.baobab.core.ephemeral.Ephemeral.CODE_TRIES; i++) {
            assertThat(codes.checkCode("ann@example.com", wrong)).isFalse();
        }
        assertThat(codes.checkCode("ann@example.com", next)).as("five wrong tries end the code").isFalse();
        // A new code starts with a clean count.
        String fresh = codes.issueCode("ann@example.com");
        assertThat(codes.checkCode("ann@example.com", fresh)).isTrue();
    }

    @ParameterizedTest
    @MethodSource("stores")
    void rankingsKeepTheHighestAndUniqueCountsCountEachMemberOncePerDay(BaobabSharedStore store) {
        String name = "test.rank-" + UUID.randomUUID().toString().substring(0, 8);
        var rankings = new com.baobab.core.ranking.BaobabRankings(store);
        TenantContext.setCurrent(TenantContext.system("alpha"));
        var ranking = rankings.named(name).keeping(3);
        for (int i = 0; i < 5; i++) ranking.add("apollo");
        ranking.add("borealis", 3);
        ranking.add("cassini");
        assertThat(ranking.add("cassini", 1.5)).isEqualTo(2.5);
        ranking.add("dawn", 0.5); // lowest of four: dropped, as only three are kept
        assertThat(ranking.top(10)).extracting(com.baobab.core.shared.Ranked::member).containsExactly("apollo", "borealis", "cassini");
        assertThat(ranking.top(1)).singleElement().satisfies(top -> assertThat(top.score()).isEqualTo(5));
        assertThat(ranking.score("dawn")).isNull();
        assertThat(ranking.remove("borealis")).isTrue();
        assertThat(ranking.top(10)).extracting(com.baobab.core.shared.Ranked::member).containsExactly("apollo", "cassini");
        TenantContext.setCurrent(TenantContext.system("beta"));
        assertThat(rankings.named(name).top(10)).as("each workspace has its own").isEmpty();
        assertThatThrownBy(() -> rankings.named(name).keeping(10_001)).isInstanceOf(com.baobab.core.exception.BaobabValidationException.class);

        // Unique counts: per day in the workspace's time zone, each member once.
        var day = new java.util.concurrent.atomic.AtomicReference<>(java.time.Instant.parse("2026-12-28T21:30:00Z"));
        java.time.Clock clock = new java.time.Clock() {
            @Override public java.time.ZoneId getZone() { return java.time.ZoneOffset.UTC; }
            @Override public java.time.Clock withZone(java.time.ZoneId zone) { return java.time.Clock.fixed(day.get(), zone); }
            @Override public java.time.Instant instant() { return day.get(); }
        };
        var uniques = new com.baobab.core.unique.BaobabUniques(store, clock, () -> java.time.ZoneId.of("Africa/Harare"));
        TenantContext.setCurrent(TenantContext.system("alpha"));
        var people = uniques.named(name);
        assertThat(people.add("tendai")).isTrue();
        assertThat(people.add("tendai")).as("already counted today").isFalse();
        people.add("rudo");
        assertThat(people.count()).isEqualTo(2);
        assertThat(people.countOn(java.time.LocalDate.parse("2026-12-28"))).as("21:30 UTC is 23:30 in Harare").isEqualTo(2);
        day.set(java.time.Instant.parse("2026-12-28T22:30:00Z")); // 00:30 on the 29th in Harare
        assertThat(people.count()).as("a new day starts empty").isZero();
        people.add("tendai");
        people.add("chipo");
        assertThat(people.count()).isEqualTo(2);
        assertThat(people.countLastDays(2)).as("tendai once across both days").isEqualTo(3);
        TenantContext.setCurrent(TenantContext.system("beta"));
        assertThat(uniques.named(name).countLastDays(2)).isZero();
        for (int i = 0; i < 5_000; i++) uniques.named(name).add("person-" + i);
        assertThat(uniques.named(name).count()).as("an estimate in Redis, within 2%").isBetween(4_900L, 5_100L);
    }

    @ParameterizedTest
    @MethodSource("stores")
    void aBurstOfTheSameWorkRunsOncePerWindowPlusOnceAtTheEnd(BaobabSharedStore store) throws Exception {
        String name = "test.coalesce-" + UUID.randomUUID().toString().substring(0, 8);
        var serverA = new com.baobab.core.coalesce.BaobabCoalescing(store);
        var serverB = new com.baobab.core.coalesce.BaobabCoalescing(store);
        var runs = new java.util.concurrent.atomic.AtomicInteger();
        var latest = new java.util.concurrent.atomic.AtomicInteger();
        var seen = new java.util.concurrent.atomic.AtomicInteger();
        var workspaces = java.util.concurrent.ConcurrentHashMap.<String>newKeySet();
        Runnable work = () -> {
            runs.incrementAndGet();
            seen.set(latest.get());
            workspaces.add(TenantContext.requireTenantId());
        };
        TenantContext.setCurrent(TenantContext.system("alpha"));
        int started = 0;
        for (int i = 1; i <= 200; i++) {
            latest.set(i);
            var server = i % 2 == 0 ? serverA : serverB;
            if (server.named(name).atMostEvery(Duration.ofMillis(300)).run(work)) started++;
        }
        assertThat(started).as("one call in the burst starts the run").isEqualTo(1);
        long until = System.currentTimeMillis() + 5_000;
        while (seen.get() < 200 && System.currentTimeMillis() < until) pause(50);
        pause(700);
        assertThat(runs.get()).as("200 calls, two servers: the first run and one more at the window's end").isEqualTo(2);
        assertThat(seen.get()).as("the trailing run sees the last change").isEqualTo(200);
        assertThat(workspaces).containsExactly("alpha");

        // Another workspace has its own window.
        TenantContext.setCurrent(TenantContext.system("beta"));
        assertThat(serverA.named(name).atMostEvery(Duration.ofMillis(300)).run(work)).isTrue();
        pause(500);
        assertThat(runs.get()).isEqualTo(3);
        assertThat(workspaces).containsExactlyInAnyOrder("alpha", "beta");

        // After a quiet window the next call runs at once again.
        TenantContext.setCurrent(TenantContext.system("alpha"));
        assertThat(serverB.named(name).atMostEvery(Duration.ofMillis(300)).run(work)).isTrue();
        pause(500);
        assertThat(runs.get()).isEqualTo(4);
        serverA.close();
        serverB.close();
    }

    @ParameterizedTest
    @MethodSource("stores")
    void streamsKeepOrderShareWorkInAGroupRetryAndSetAsideWhatKeepsFailing(BaobabSharedStore store) throws Exception {
        String name = "test.stream-" + UUID.randomUUID().toString().substring(0, 8);
        String key = "test:stream:" + name;
        store.streamAdd(key, "before the group", 100);
        assertThat(store.streamRead(key, "g", "c1", 10)).as("a new group starts at the end").isEmpty();
        String first = store.streamAdd(key, "one", 100);
        store.streamAdd(key, "two", 100);
        assertThat(store.streamRead(key, "g", "c1", 10)).extracting(com.baobab.core.shared.StreamEntry::value).containsExactly("one", "two");
        assertThat(store.streamRead(key, "g", "c1", 10)).isEmpty();
        pause(60);
        assertThat(store.streamClaim(key, "g", "c2", Duration.ofMillis(50), 10)).as("unacknowledged entries can be taken over")
                .extracting(com.baobab.core.shared.StreamEntry::value).containsExactly("one", "two");
        store.streamAck(key, "g", java.util.List.of(first));
        pause(60);
        assertThat(store.streamClaim(key, "g", "c1", Duration.ofMillis(50), 10)).extracting(com.baobab.core.shared.StreamEntry::value).containsExactly("two");
        assertThat(store.streamRange(key, null, 10)).extracting(com.baobab.core.shared.StreamEntry::value).containsExactly("before the group", "one", "two");
        assertThat(store.streamRange(key, first, 10)).extracting(com.baobab.core.shared.StreamEntry::value).containsExactly("two");

        // Two servers in one group: each event handled once between them, in its own workspace.
        var serverA = new com.baobab.core.stream.BaobabStreams(store, Duration.ofMillis(200));
        var serverB = new com.baobab.core.stream.BaobabStreams(store, Duration.ofMillis(200));
        var handled = new java.util.concurrent.ConcurrentHashMap<String, String>();
        var counts = new java.util.concurrent.atomic.AtomicInteger();
        java.util.function.Consumer<com.baobab.core.stream.StreamEvent> handler = event -> {
            if ("bad".equals(event.text("kind"))) throw new IllegalStateException("cannot post");
            counts.incrementAndGet();
            handled.put(event.text("n"), TenantContext.requireTenantId());
        };
        serverA.handle(name, "ledger", handler);
        serverB.handle(name, "ledger", handler);
        pause(300);
        TenantContext.setCurrent(TenantContext.system("alpha"));
        var stream = serverA.named(name);
        for (int i = 0; i < 40; i++) stream.add(java.util.Map.of("n", Integer.toString(i)));
        stream.add(java.util.Map.of("kind", "bad"));
        TenantContext.setCurrent(TenantContext.system("beta"));
        stream.add(java.util.Map.of("n", "beta"));
        long until = System.currentTimeMillis() + 10_000;
        while (handled.size() < 41 && System.currentTimeMillis() < until) pause(50);
        assertThat(handled).hasSize(41);
        assertThat(handled.get("beta")).isEqualTo("beta");
        assertThat(handled.get("7")).isEqualTo("alpha");
        until = System.currentTimeMillis() + 15_000;
        var dead = serverA.named(name + ".dead");
        TenantContext.setCurrent(TenantContext.system("alpha"));
        while (dead.read(null, 10).events().isEmpty() && System.currentTimeMillis() < until) pause(100);
        assertThat(dead.read(null, 10).events()).singleElement().satisfies(event -> {
            assertThat(event.text("group")).isEqualTo("ledger");
            assertThat(event.text("failure")).isEqualTo("IllegalStateException");
        });
        assertThat(counts.get()).as("each good event once, not once per server").isEqualTo(41);
        assertThat(stream.read(null, 100).events()).as("history, this workspace only").hasSize(41);
        serverA.close();
        serverB.close();
    }

    @ParameterizedTest
    @MethodSource("stores")
    void groupEntriesExpireOneByOneAndPresenceSeesTheOthers(BaobabSharedStore store) throws Exception {
        String group = "test:group:" + UUID.randomUUID();
        store.entryPut(group, "a", "1", Duration.ofMillis(300));
        store.entryPut(group, "b", "2", Duration.ofSeconds(5));
        assertThat(store.entries(group)).containsOnlyKeys("a", "b");
        pause(400);
        assertThat(store.entries(group)).as("each entry keeps its own expiry").containsOnlyKeys("b");
        assertThat(store.entryDelete(group, "b")).isTrue();
        assertThat(store.entries(group)).isEmpty();

        var presence = new com.baobab.core.presence.BaobabPresence(store, null);
        String loan = "LN-" + UUID.randomUUID();
        TenantContext.setCurrent(new com.baobab.core.security.TenantExecution("alpha", "ana@example.com", java.util.Set.of(), false));
        assertThat(presence.here("Loan", loan, false)).isEmpty();
        TenantContext.setCurrent(new com.baobab.core.security.TenantExecution("alpha", "ben@example.com", java.util.Set.of(), false));
        var others = presence.here("Loan", loan, true);
        assertThat(others).extracting(com.baobab.core.presence.BaobabPresence.Here::user).containsExactly("ana@example.com");
        TenantContext.setCurrent(new com.baobab.core.security.TenantExecution("alpha", "ana@example.com", java.util.Set.of(), false));
        assertThat(presence.here("Loan", loan, false)).singleElement().satisfies(ben -> {
            assertThat(ben.user()).isEqualTo("ben@example.com");
            assertThat(ben.editing()).isTrue();
        });
        TenantContext.setCurrent(new com.baobab.core.security.TenantExecution("beta", "cara@example.com", java.util.Set.of(), false));
        assertThat(presence.here("Loan", loan, false)).as("another workspace's people are not shown").isEmpty();
        TenantContext.setCurrent(new com.baobab.core.security.TenantExecution("alpha", "ben@example.com", java.util.Set.of(), false));
        presence.leave("Loan", loan);
        assertThat(presence.who("Loan", loan)).extracting(com.baobab.core.presence.BaobabPresence.Here::user).containsExactly("ana@example.com");
    }

    @ParameterizedTest
    @MethodSource("stores")
    void progressIsThinnedOutAndReadBackFromAnotherServer(BaobabSharedStore store) {
        var clock = new MovableClock(1_000_000);
        var tracker = new com.baobab.core.progress.BaobabProgressTracker(store, null, clock);
        TenantContext.setCurrent(TenantContext.system("alpha"));
        var progress = tracker.of("rows:1").start(200, "Checking");
        progress.add(1);
        assertThat(tracker.read("rows:1").orElseThrow().done()).as("same percent, under a second: not kept yet").isZero();
        progress.add(1);
        assertThat(tracker.read("rows:1").orElseThrow().percent()).as("a new percent is kept at once").isEqualTo(1);
        progress.finish("Done");
        var other = new com.baobab.core.progress.BaobabProgressTracker(store, null, clock);
        var state = other.read("rows:1").orElseThrow();
        assertThat(state.finished()).isTrue();
        assertThat(state.done()).isEqualTo(200);
        assertThat(state.percent()).isEqualTo(100);
        TenantContext.setCurrent(TenantContext.system("beta"));
        assertThat(other.read("rows:1")).as("kept apart by workspace").isEmpty();
        assertThat(other.read("bad/key")).isEmpty();
        assertThatThrownBy(() -> other.of("bad key")).isInstanceOf(BaobabValidationException.class);
    }

    @ParameterizedTest
    @MethodSource("stores")
    void countersAddAtomicallyKeepWorkspacesApartAndRestartWhenTheyExpire(BaobabSharedStore store) throws Exception {
        com.baobab.core.counter.BaobabCounters counters = new com.baobab.core.counter.BaobabCounters(store,
                new SharedLimits(10_000, Duration.ofHours(1)));
        com.baobab.core.counter.BaobabCounter quotes = counters.named("test.quotes");
        TenantContext.setCurrent(TenantContext.system("alpha"));
        assertThat(quotes.get("customer-1")).isZero();
        int callers = 40;
        var pool = java.util.concurrent.Executors.newFixedThreadPool(8);
        var done = new java.util.concurrent.CountDownLatch(callers);
        var execution = TenantContext.current().orElseThrow();
        for (int i = 0; i < callers; i++) {
            pool.submit(() -> {
                try {
                    TenantContext.runAs(execution, () -> quotes.add("customer-1"));
                } finally {
                    done.countDown();
                }
            });
        }
        assertThat(done.await(10, java.util.concurrent.TimeUnit.SECONDS)).isTrue();
        pool.shutdown();
        assertThat(quotes.get("customer-1")).as("no add is lost").isEqualTo(callers);
        assertThat(quotes.add("customer-1", -5)).isEqualTo(callers - 5);
        assertThat(quotes.getAll(java.util.List.of("customer-1", "customer-2"))).containsExactly(
                java.util.Map.entry("customer-1", (long) callers - 5), java.util.Map.entry("customer-2", 0L));

        TenantContext.setCurrent(TenantContext.system("beta"));
        assertThat(quotes.get("customer-1")).as("another workspace counts apart").isZero();
        assertThat(quotes.inWorkspace("alpha").get("customer-1")).isEqualTo(callers - 5);
        quotes.siteWide().add("customer-1");
        assertThat(quotes.siteWide().get("customer-1")).isEqualTo(1);

        counters.recordChanged("Loan");
        counters.recordChanged("Loan");
        assertThat(counters.recordChanges("Loan")).isEqualTo(2);
        assertThat(counters.recordChanges("Invoice")).isZero();

        TenantContext.setCurrent(TenantContext.system("alpha"));
        quotes.reset("customer-1");
        assertThat(quotes.get("customer-1")).isZero();
        com.baobab.core.counter.BaobabCounter brief = counters.named("test.brief").keptFor(Duration.ofMillis(300));
        brief.add("x");
        pause(350);
        assertThat(brief.get("x")).as("kept from the first add, then from zero").isZero();
        assertThatThrownBy(() -> quotes.add(" ")).isInstanceOf(BaobabValidationException.class);
        assertThatThrownBy(() -> counters.named("bad name")).isInstanceOf(BaobabValidationException.class);
    }

    @ParameterizedTest
    @MethodSource("stores")
    void idempotentWorkRunsOnceWhateverTheRetriesAndAFailureMayRunAgain(BaobabSharedStore store) throws Exception {
        com.baobab.core.idempotency.BaobabIdempotency charges = new com.baobab.core.idempotency.BaobabIdempotencies(store,
                new SharedLimits(1_000_000, java.time.Duration.ofDays(7))).named("test.charge", java.time.Duration.ofHours(1));
        java.util.concurrent.atomic.AtomicInteger charged = new java.util.concurrent.atomic.AtomicInteger();
        java.util.List<java.util.concurrent.Future<String>> answers = new ArrayList<>();
        try (var threads = java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor()) {
            for (int i = 0; i < 20; i++) answers.add(threads.submit(() -> charges.run("payment-1", String.class, () -> {
                pause(100);
                return "receipt-" + charged.incrementAndGet();
            })));
        }
        for (var answer : answers) assertThat(answer.get()).isEqualTo("receipt-1");
        assertThat(charged.get()).isEqualTo(1);

        assertThatThrownBy(() -> charges.run("payment-2", String.class, () -> { throw new IllegalStateException("gateway down"); }))
                .hasMessage("gateway down");
        assertThat(charges.run("payment-2", String.class, () -> "receipt-2")).as("a failure keeps nothing").isEqualTo("receipt-2");

        var claim = charges.claim("request-1", "fingerprint-a");
        assertThat(claim.outcome()).isEqualTo(com.baobab.core.idempotency.BaobabIdempotency.Outcome.FIRST);
        assertThat(charges.claim("request-1", "fingerprint-a").outcome()).isEqualTo(com.baobab.core.idempotency.BaobabIdempotency.Outcome.RUNNING);
        assertThat(charges.claim("request-1", "fingerprint-b").outcome()).isEqualTo(com.baobab.core.idempotency.BaobabIdempotency.Outcome.DIFFERENT_REQUEST);
        assertThat(charges.complete("request-1", "not-the-token", "{}")).isFalse();
        assertThat(charges.complete("request-1", claim.token(), "{\"ok\":true}")).isTrue();
        var done = charges.claim("request-1", "fingerprint-a");
        assertThat(done.outcome()).isEqualTo(com.baobab.core.idempotency.BaobabIdempotency.Outcome.DONE);
        assertThat(done.answer()).isEqualTo("{\"ok\":true}");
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

    @ParameterizedTest
    @MethodSource("stores")
    void permitsHandOutAtMostSoManyAndLapseWithTheirLease(BaobabSharedStore store) throws Exception {
        assertThat(store.permitTake("p", "a", Duration.ofMillis(300), 2)).isTrue();
        assertThat(store.permitTake("p", "b", Duration.ofSeconds(5), 2)).isTrue();
        assertThat(store.permitTake("p", "c", Duration.ofSeconds(5), 2)).as("full").isFalse();
        assertThat(store.permitTake("p", "a", Duration.ofMillis(300), 2)).as("a holder renews its own place").isTrue();
        assertThat(store.entryDelete("p", "b")).isTrue();
        assertThat(store.permitTake("p", "c", Duration.ofSeconds(5), 2)).isTrue();
        Thread.sleep(450);   // a's lease lapsed, as when its server stops
        assertThat(store.permitTake("p", "d", Duration.ofSeconds(5), 2)).isTrue();
        assertThat(store.permitTake("p", "e", Duration.ofSeconds(5), 2)).isFalse();
    }

    @ParameterizedTest
    @MethodSource("stores")
    void manyServersAtOnceNeverHoldMoreThanAllowed(BaobabSharedStore store) throws Exception {
        java.util.concurrent.atomic.AtomicInteger taken = new java.util.concurrent.atomic.AtomicInteger();
        try (var pool = java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor()) {
            for (int i = 0; i < 50; i++) {
                String holder = "h" + i;
                pool.submit(() -> { if (store.permitTake("race", holder, Duration.ofSeconds(5), 3)) taken.incrementAndGet(); });
            }
        }
        assertThat(taken.get()).isEqualTo(3);
    }
}
