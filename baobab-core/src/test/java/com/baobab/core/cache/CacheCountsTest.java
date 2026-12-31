package com.baobab.core.cache;

import static org.assertj.core.api.Assertions.assertThat;

import com.baobab.core.security.TenantContext;
import com.baobab.core.security.TenantExecution;
import com.baobab.core.shared.MemorySharedStore;
import com.baobab.core.shared.SharedLimits;
import java.time.Duration;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/** Hits and misses are counted in memory, by cache and workspace, and a cache can be cleared in every workspace it used. */
class CacheCountsTest {
    private final MemorySharedStore store = new MemorySharedStore(1_000);
    private final BaobabSharedCaches caches = new BaobabSharedCaches(store, new SharedLimits(200, Duration.ofHours(1)));

    @AfterEach
    void clear() {
        TenantContext.clear();
    }

    private static void in(String workspace) {
        TenantContext.setCurrent(new TenantExecution(workspace, "u1", Set.of(), false));
    }

    @Test
    void countsHitsAndMissesWithTheWorkspacesUsed() {
        in("alpha");
        caches.named("billing.rates").get("USD", String.class, Duration.ofMinutes(5), () -> "26.5");   // miss
        caches.named("billing.rates").get("USD", String.class, Duration.ofMinutes(5), () -> "never");  // hit
        caches.named("billing.rates").get("EUR", String.class);                                         // miss
        in("beta");
        caches.named("billing.rates").get("USD", String.class, Duration.ofMinutes(5), () -> "27");     // miss
        caches.named("billing.rates").siteWide().get("ZWG", String.class);                             // miss

        assertThat(caches.uses()).singleElement().satisfies(use -> {
            assertThat(use.name()).isEqualTo("billing.rates");
            assertThat(use.hits()).isEqualTo(1);
            assertThat(use.misses()).isEqualTo(4);
            assertThat(use.hitPercent()).isEqualTo(20);
            assertThat(use.scopes()).containsExactlyInAnyOrder("alpha", "beta", "site");
        });
    }

    @Test
    void clearingDropsTheCacheInEveryWorkspaceGivenAndNoOther() {
        in("alpha");
        caches.named("billing.rates").put("USD", "26.5", Duration.ofMinutes(5));
        caches.named("billing.rates").perUser().put("mine", "x", Duration.ofMinutes(5));
        caches.named("other.cache").put("USD", "1", Duration.ofMinutes(5));
        in("beta");
        caches.named("billing.rates").put("USD", "27", Duration.ofMinutes(5));

        assertThat(caches.clear("billing.rates", List.of("alpha", "beta"))).isEqualTo(3);
        assertThat(caches.named("billing.rates").get("USD", String.class)).isEmpty();
        in("alpha");
        assertThat(caches.named("billing.rates").get("USD", String.class)).isEmpty();
        assertThat(caches.named("other.cache").get("USD", String.class)).contains("1");
    }

    @Test
    void noReadIsCountedBeforeTheFirst() {
        assertThat(new CacheUse("x", 0, 0, List.of()).hitPercent()).isEqualTo(-1);
    }
}
