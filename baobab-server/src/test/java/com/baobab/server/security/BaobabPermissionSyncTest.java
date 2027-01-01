package com.baobab.server.security;

import com.baobab.core.cache.BaobabCaches;
import com.baobab.core.coalesce.BaobabCoalescing;
import com.baobab.core.security.BaobabPermissionCache;
import com.baobab.core.shared.MemorySharedStore;
import com.baobab.core.siteevent.BaobabSiteEvents;
import com.baobab.server.shared.TestSiteBus;
import java.time.Duration;
import org.awaitility.Awaitility;
import org.springframework.cache.concurrent.ConcurrentMapCacheManager;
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

    @Test
    void aReadChecksForChangesOnlyOnceTheIntervalHasPassed() throws Exception {
        Server first = new Server(0.2);
        Server second = new Server(0.2);
        first.sync.start();
        second.sync.start();
        assertThat(second.permissionsLoaded()).isEqualTo(1);

        first.cache.invalidateAll();
        assertThat(second.permissionsLoaded()).as("within the interval the cache is used").isEqualTo(1);

        second.records.shared("documents").put("User:clerk", "enabled");
        second.records.shared("documents").put("Task:TASK-1", "open");
        first.records.shared("documents").put("Task:TASK-2", "open");
        Thread.sleep(250);
        assertThat(second.permissionsLoaded()).as("the first read after the interval sees the change").isEqualTo(2);
        assertThat(second.records.shared("documents").get("User:clerk")).as("records cached before the change are dropped").isNull();
        assertThat(second.records.shared("documents").get("Task:TASK-1")).as("other records stay cached").isNotNull();
        Thread.sleep(250);
        first.permissionsLoaded();
        assertThat(first.records.shared("documents").get("Task:TASK-2")).as("the saving server keeps its cache").isNotNull();
        assertThat(second.permissionsLoaded()).as("and nothing changed since").isEqualTo(2);
    }

    @Test
    void withSiteEventsTheOtherServersDropTheirCopiesAtOnce() {
        TestSiteBus bus = new TestSiteBus();
        Server first = new Server(3600);   // the counter alone would take an hour
        Server second = new Server(3600);
        first.joins(bus);
        second.joins(bus);
        first.sync.start();
        second.sync.start();
        assertThat(second.permissionsLoaded()).isEqualTo(1);
        assertThat(first.permissionsLoaded()).isEqualTo(1);
        second.records.shared("documents").put("User:clerk", "enabled");
        first.records.shared("documents").put("Task:TASK-2", "open");

        first.cache.invalidateAll();

        Awaitility.await().atMost(Duration.ofSeconds(5))
                .until(() -> second.records.shared("documents").get("User:clerk") == null);
        assertThat(second.permissionsLoaded()).as("reloaded at once").isEqualTo(2);
        assertThat(first.permissionsLoaded()).as("its own change cleared it once").isEqualTo(2);
        assertThat(first.records.shared("documents").get("Task:TASK-2")).as("the sender ignores its own message").isNotNull();
    }

    @Test
    void aBurstOfChangesSendsAFewMessagesAndTheLastOneIsNeverMissed() {
        TestSiteBus bus = new TestSiteBus();
        var folding = new BaobabCoalescing(new MemorySharedStore(1000));
        Server first = new Server(3600);
        Server second = new Server(3600);
        first.joins(bus);
        second.joins(bus);
        first.sync.coalescing(folding);
        second.sync.coalescing(folding);
        AtomicInteger messages = new AtomicInteger();
        bus.server().subscribe(BaobabPermissionSync.TOPIC, event -> messages.incrementAndGet());
        first.sync.start();
        second.sync.start();

        for (int i = 0; i < 200; i++) (i % 2 == 0 ? first : second).cache.invalidateAll();   // an import of 200 users
        int duringBurst = messages.get();
        assertThat(duringBurst).as("the first change goes out at once, the rest wait for their window").isBetween(1, 4);

        second.records.shared("documents").put("User:clerk", "enabled");   // cached after the first message
        Awaitility.await().atMost(Duration.ofSeconds(5))
                .until(() -> second.records.shared("documents").get("User:clerk") == null);
        assertThat(messages.get()).as("one more after the window, for the changes folded into it").isEqualTo(duringBurst + 1);
        folding.close();
    }

    private final class Server {
        private final AtomicInteger loads = new AtomicInteger();
        private BaobabPermissionSync sync;
        private final BaobabCaches records = new BaobabCaches(new ConcurrentMapCacheManager("documents"));
        private final BaobabPermissionCache cache = new BaobabPermissionCache(30,
                event -> sync.permissionsChanged((BaobabPermissionCache.PermissionsChanged) event));

        Server() {
            this(2);
        }

        Server(double syncSeconds) {
            sync = new BaobabPermissionSync(sharedDatabase, cache, records, syncSeconds);
        }

        void joins(TestSiteBus bus) {
            BaobabSiteEvents events = bus.server();
            sync.siteEvents(events);
            events.subscribe(BaobabPermissionSync.TOPIC, sync::changedElsewhere);
        }

        int permissionsLoaded() {
            return cache.get("user", loads::incrementAndGet);
        }
    }
}
