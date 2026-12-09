package com.baobab.core.cache;

import com.baobab.core.security.TenantContext;
import com.baobab.core.security.TenantExecution;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class InMemoryBaobabCacheManagerTest {

    @AfterEach
    void tearDown() {
        TenantContext.clear();
    }

    @Test
    void shouldKeepTenantScopedEntriesIsolated() {
        InMemoryBaobabCacheManager cacheManager = new InMemoryBaobabCacheManager();
        BaobabCacheRegion region = cacheManager.region("docs", CacheScope.TENANT);

        TenantContext.setCurrent(new TenantExecution("tenant-a", "alice", Set.of("Admin"), false));
        region.put("Task:TASK-1", "alpha");

        TenantContext.setCurrent(new TenantExecution("tenant-b", "bob", Set.of("Admin"), false));
        assertThat(region.get("Task:TASK-1")).isEmpty();

        region.put("Task:TASK-1", "beta");

        TenantContext.setCurrent(new TenantExecution("tenant-a", "alice", Set.of("Admin"), false));
        assertThat(region.get("Task:TASK-1")).contains("alpha");
    }

    @Test
    void evictEverywhereRemovesTheKeyForEveryTenantAndKeepsOtherKeys() {
        BaobabCacheRegion region = new InMemoryBaobabCacheManager().region("forms", CacheScope.TENANT);
        for (String tenant : new String[]{"tenant-a", "tenant-b"}) {
            TenantContext.setCurrent(new TenantExecution(tenant, "alice", Set.of("Admin"), false));
            region.put("User", tenant + "-user-form");
            region.put("Role", tenant + "-role-form");
        }

        region.evictEverywhere("User");

        for (String tenant : new String[]{"tenant-a", "tenant-b"}) {
            TenantContext.setCurrent(new TenantExecution(tenant, "alice", Set.of("Admin"), false));
            assertThat(region.get("User")).isEmpty();
            assertThat(region.get("Role")).contains(tenant + "-role-form");
        }
    }

    @Test
    void shouldExpireEntriesAfterTtl() throws InterruptedException {
        InMemoryBaobabCacheManager cacheManager = new InMemoryBaobabCacheManager();
        BaobabCacheRegion region = cacheManager.region("runtime", CacheScope.GLOBAL);

        region.put("engine:status", "up", Duration.ofMillis(20));
        assertThat(region.get("engine:status")).contains("up");

        Thread.sleep(30);

        assertThat(region.get("engine:status")).isEmpty();
    }
}
