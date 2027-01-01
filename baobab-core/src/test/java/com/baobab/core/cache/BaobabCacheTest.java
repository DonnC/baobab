package com.baobab.core.cache;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.baobab.core.exception.BaobabValidationException;
import com.baobab.core.security.TenantContext;
import com.baobab.core.security.TenantExecution;
import com.baobab.core.shared.MemorySharedStore;
import com.baobab.core.shared.SharedLimits;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Future;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

class BaobabCacheTest {

    record Rate(String pair, double value) {
    }

    private final MemorySharedStore store = new MemorySharedStore(1_000);
    private final BaobabSharedCaches caches = new BaobabSharedCaches(store, new SharedLimits(200, Duration.ofHours(1)));

    @AfterEach
    void clear() {
        TenantContext.clear();
    }

    private static void as(String workspace, String user) {
        TenantContext.setCurrent(new TenantExecution(workspace, user, Set.of(), false));
    }

    @Test
    void keepsRecordsAsJsonAndSeparatesWorkspaces() {
        as("alpha", "u1");
        caches.named("billing.rates").put("USD", new Rate("USD", 26.5), Duration.ofMinutes(5));
        assertThat(caches.named("billing.rates").get("USD", Rate.class)).contains(new Rate("USD", 26.5));
        as("beta", "u1");
        assertThat(caches.named("billing.rates").get("USD", Rate.class)).isEmpty();
    }

    @Test
    void perUserAndSiteWideScopes() {
        as("alpha", "u1");
        caches.named("task.summary").perUser().put("today", "u1's", Duration.ofMinutes(1));
        caches.named("task.summary").siteWide().put("today", "everyone's", Duration.ofMinutes(1));
        as("alpha", "u2");
        assertThat(caches.named("task.summary").perUser().get("today", String.class)).isEmpty();
        as("beta", "u2");
        assertThat(caches.named("task.summary").siteWide().get("today", String.class)).contains("everyone's");
    }

    @Test
    void computesAMissingValueOnceForManyCallers() throws Exception {
        AtomicInteger computed = new AtomicInteger();
        CountDownLatch start = new CountDownLatch(1);
        List<Future<String>> answers = new ArrayList<>();
        try (ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor()) {
            for (int i = 0; i < 20; i++) {
                answers.add(pool.submit(() -> {
                    as("alpha", "u1");
                    start.await();
                    return caches.named("slow").get("k", String.class, Duration.ofMinutes(1), () -> {
                        computed.incrementAndGet();
                        sleep(200);
                        return "value";
                    });
                }));
            }
            start.countDown();
            for (Future<String> answer : answers) assertThat(answer.get()).isEqualTo("value");
        }
        assertThat(computed).hasValue(1);
    }

    @Test
    void tooLargeValuesAreNotKeptAndNullIsNotKept() {
        as("alpha", "u1");
        BaobabCache cache = caches.named("big");
        cache.put("k", "x".repeat(500), Duration.ofMinutes(1));
        assertThat(cache.get("k", String.class)).isEmpty();
        AtomicInteger calls = new AtomicInteger();
        cache.get("n", String.class, Duration.ofMinutes(1), () -> { calls.incrementAndGet(); return null; });
        cache.get("n", String.class, Duration.ofMinutes(1), () -> { calls.incrementAndGet(); return null; });
        assertThat(calls).hasValue(2);
    }

    @Test
    void unreadableValuesAreAMissAndClearDropsOnlyTheScope() {
        as("alpha", "u1");
        caches.named("c").put("k", "text", Duration.ofMinutes(1));
        assertThat(caches.named("c").get("k", Rate.class)).isEmpty();
        assertThat(caches.named("c").get("k", String.class)).isEmpty();
        caches.named("c").put("a", "1", Duration.ofMinutes(1));
        caches.named("c").put("b", "2", Duration.ofMinutes(1));
        caches.named("other").put("a", "1", Duration.ofMinutes(1));
        as("beta", "u1");
        caches.named("c").put("a", "1", Duration.ofMinutes(1));
        as("alpha", "u1");
        assertThat(caches.named("c").clear()).isEqualTo(2);
        assertThat(caches.named("other").get("a", String.class)).contains("1");
        as("beta", "u1");
        assertThat(caches.named("c").get("a", String.class)).contains("1");
    }

    @Test
    void expiryIsRequiredAndCappedAndNamesAreChecked() {
        as("alpha", "u1");
        assertThatThrownBy(() -> caches.named("c").put("k", "v", Duration.ZERO)).isInstanceOf(BaobabValidationException.class);
        assertThatThrownBy(() -> caches.named("bad name")).isInstanceOf(BaobabValidationException.class);
        caches.named("c").put("k", "v", Duration.ofDays(365));
        assertThat(caches.named("c").get("k", String.class)).contains("v");
        TenantContext.clear();
        assertThatThrownBy(() -> caches.named("c").get("k", String.class)).isInstanceOf(BaobabValidationException.class);
    }

    private static void sleep(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
