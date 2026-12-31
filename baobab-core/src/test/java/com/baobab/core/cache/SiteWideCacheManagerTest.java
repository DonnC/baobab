package com.baobab.core.cache;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.baobab.core.siteevent.BaobabSiteEvents;
import com.baobab.core.siteevent.MemorySiteEventTransport;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.cache.Cache;
import org.springframework.cache.concurrent.ConcurrentMapCacheManager;

class SiteWideCacheManagerTest {

    private final MemorySiteEventTransport wire = new MemorySiteEventTransport();
    private final ConcurrentMapCacheManager localA = new ConcurrentMapCacheManager("documents");
    private final ConcurrentMapCacheManager localB = new ConcurrentMapCacheManager("documents");
    private final SiteWideCacheManager serverA = new SiteWideCacheManager(localA, new BaobabSiteEvents(wire));
    private final SiteWideCacheManager serverB = new SiteWideCacheManager(localB, new BaobabSiteEvents(wire));

    @Test
    void anEvictionOnOneServerDropsTheSameEntryOnTheOthers() {
        UUID id = UUID.randomUUID();
        List<Object> keys = List.of(new WorkspaceKey("alpha", "TASK-1"), new WorkspaceKey("alpha", 7L), "plain", id, 3);
        for (Object key : keys) {
            serverA.getCache("documents").put(key, "a");
            serverB.getCache("documents").put(key, "b");
        }
        serverB.getCache("documents").put(new WorkspaceKey("beta", "TASK-1"), "other workspace");
        for (Object key : keys) serverA.getCache("documents").evict(key);

        Cache onB = localB.getCache("documents");
        await().atMost(Duration.ofSeconds(2)).untilAsserted(() -> {
            for (Object key : keys) assertThat(onB.get(key)).as(key.toString()).isNull();
        });
        assertThat(onB.get(new WorkspaceKey("beta", "TASK-1"))).isNotNull();
    }

    @Test
    void clearsAndKeysThatCannotTravelClearTheWholeCacheElsewhere() {
        serverB.getCache("documents").put("keep?", "b");
        serverA.getCache("documents").evict(new Object());
        await().atMost(Duration.ofSeconds(2)).until(() -> localB.getCache("documents").get("keep?") == null);
        serverB.getCache("documents").put("again", "b");
        serverA.getCache("documents").clear();
        await().atMost(Duration.ofSeconds(2)).until(() -> localB.getCache("documents").get("again") == null);
    }

    @Test
    void theSenderKeepsWhatItPutBackAfterItsOwnEviction() throws Exception {
        Cache cache = serverA.getCache("documents");
        cache.evict("k");
        cache.put("k", "fresh");
        Thread.sleep(200);
        assertThat(cache.get("k").get()).as("its own event does not drop the fresh value").isEqualTo("fresh");
    }
}
