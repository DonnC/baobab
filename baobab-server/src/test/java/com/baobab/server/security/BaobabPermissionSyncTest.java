package com.baobab.server.security;

import com.baobab.core.security.BaobabPermissionCache;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

class BaobabPermissionSyncTest {

    private final JdbcTemplate sharedDatabase = new JdbcTemplate(
            new DriverManagerDataSource("jdbc:h2:mem:permission_sync;DB_CLOSE_DELAY=-1", "sa", ""));

    @Test
    void aChangeOnOneServerClearsTheOthersCache() {
        Server first = new Server();
        Server second = new Server();
        first.sync.prepare();
        first.sync.poll();
        second.sync.poll();

        assertThat(second.permissionsLoaded()).isEqualTo(1);
        assertThat(second.permissionsLoaded()).as("cached").isEqualTo(1);

        first.cache.invalidateAll();   // publishes PermissionsChanged, which first.sync announces
        second.sync.poll();

        assertThat(second.permissionsLoaded()).as("reloaded after the other server's change").isEqualTo(2);
        second.sync.poll();
        assertThat(second.permissionsLoaded()).as("nothing changed since").isEqualTo(2);
    }

    private final class Server {
        private final AtomicInteger loads = new AtomicInteger();
        private BaobabPermissionSync sync;
        private final BaobabPermissionCache cache = new BaobabPermissionCache(30,
                event -> sync.permissionsChanged((BaobabPermissionCache.PermissionsChanged) event));

        Server() {
            sync = new BaobabPermissionSync(sharedDatabase, cache, 2);
        }

        int permissionsLoaded() {
            return cache.get("user", loads::incrementAndGet);
        }
    }
}
