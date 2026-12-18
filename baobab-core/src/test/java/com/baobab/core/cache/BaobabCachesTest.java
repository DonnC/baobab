package com.baobab.core.cache;

import com.baobab.core.security.TenantContext;
import com.baobab.core.security.TenantExecution;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.cache.Cache;
import org.springframework.cache.concurrent.ConcurrentMapCacheManager;

import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class BaobabCachesTest {

    private final BaobabCaches caches = new BaobabCaches(new ConcurrentMapCacheManager());

    @AfterEach
    void tearDown() {
        TenantContext.clear();
    }

    @Test
    void workspacesDoNotSeeEachOthersEntries() {
        Cache cache = caches.workspace("docs");
        enter("tenant-a");
        cache.put("TASK-1", "alpha");
        enter("tenant-b");

        assertThat(cache.get("TASK-1")).isNull();
        cache.put("TASK-1", "beta");
        cache.evict("TASK-1");

        enter("tenant-a");
        assertThat(cache.get("TASK-1", String.class)).isEqualTo("alpha");
    }

    @Test
    void clearingRemovesEveryWorkspacesEntries() {
        Cache cache = caches.workspace("forms");
        enter("tenant-a");
        cache.put("User", "a");
        enter("tenant-b");
        cache.clear();

        enter("tenant-a");
        assertThat(cache.get("User")).isNull();
    }

    @Test
    void aSharedCacheIsTheSameForEveryWorkspace() {
        enter("tenant-a");
        caches.shared("metadata").put("User", "fields");
        enter("tenant-b");

        assertThat(caches.shared("metadata").get("User", String.class)).isEqualTo("fields");
    }

    private static void enter(String tenant) {
        TenantContext.setCurrent(new TenantExecution(tenant, "alice", Set.of("Admin"), false));
    }
}
