package com.baobab.server.shared;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import com.baobab.core.cache.SiteWideCacheManager;
import com.baobab.core.cache.WorkspaceKey;
import com.baobab.core.exception.BaobabConfigurationException;
import com.baobab.core.siteevent.BaobabOnSiteEvent;
import com.baobab.core.siteevent.BaobabSiteEvents;
import com.baobab.core.siteevent.MemorySiteEventTransport;
import com.baobab.core.siteevent.SiteEvent;
import java.time.Duration;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.support.DefaultListableBeanFactory;
import org.springframework.cache.concurrent.ConcurrentMapCacheManager;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.listener.RedisMessageListenerContainer;
import org.springframework.util.unit.DataSize;

class SiteEventsOverRedisTest {

    static class Listener {
        final LinkedBlockingQueue<SiteEvent> got = new LinkedBlockingQueue<>();

        @BaobabOnSiteEvent("task.changed")
        void changed(SiteEvent event) {
            got.add(event);
        }
    }

    static class Wrong {
        @BaobabOnSiteEvent("task.changed")
        void changed(String nope) {
        }
    }

    @Test
    void annotatedBeanMethodsAreSubscribedAndCheckedForTheirParameter() throws Exception {
        BaobabSiteEvents events = new BaobabSiteEvents(new MemorySiteEventTransport());
        DefaultListableBeanFactory beans = new DefaultListableBeanFactory();
        beans.registerSingleton("events", events);
        SiteEventMethods methods = new SiteEventMethods(beans.getBeanProvider(BaobabSiteEvents.class));
        Listener listener = (Listener) methods.postProcessAfterInitialization(new Listener(), "listener");
        events.publishSiteWide("task.changed", Map.of("id", "T-1"));
        assertThat(listener.got.poll(2, TimeUnit.SECONDS).text("id")).isEqualTo("T-1");
        assertThatThrownBy(() -> methods.postProcessAfterInitialization(new Wrong(), "wrong"))
                .isInstanceOf(BaobabConfigurationException.class).hasMessageContaining("must take one SiteEvent");
    }

    /** Two servers on one throwaway Redis: {@code BAOBAB_REDIS_TEST_URL=redis://127.0.0.1:56379}. */
    @Test
    @EnabledIfEnvironmentVariable(named = "BAOBAB_REDIS_TEST_URL", matches = "redis.*")
    void eventsAndCacheEvictionsReachTheOtherServerThroughRedis() throws Exception {
        BaobabRedisProperties properties = new BaobabRedisProperties(true, System.getenv("BAOBAB_REDIS_TEST_URL"),
                "test-" + UUID.randomUUID(), Duration.ofSeconds(2), DataSize.ofMegabytes(1), Duration.ofDays(1), 1000);
        BaobabSharedStoreConfiguration.WithRedis config = new BaobabSharedStoreConfiguration.WithRedis();
        Server a = new Server(config, properties);
        Server b = new Server(config, properties);
        try {
            LinkedBlockingQueue<SiteEvent> onB = new LinkedBlockingQueue<>();
            b.events.subscribe("task.changed", onB::add);
            ConcurrentMapCacheManager localB = new ConcurrentMapCacheManager("documents");
            SiteWideCacheManager cachesA = new SiteWideCacheManager(new ConcurrentMapCacheManager("documents"), a.events);
            new SiteWideCacheManager(localB, b.events);
            localB.getCache("documents").put(new WorkspaceKey("alpha", "TASK-1"), "stale");

            await().atMost(Duration.ofSeconds(5)).untilAsserted(() -> {
                a.events.publishSiteWide("task.changed", Map.of("id", "T-1"));
                assertThat(onB.poll(200, TimeUnit.MILLISECONDS)).isNotNull(); // retried until B's subscription is live
            });
            cachesA.getCache("documents").evict(new WorkspaceKey("alpha", "TASK-1"));
            await().atMost(Duration.ofSeconds(5)).until(() -> localB.getCache("documents").get(new WorkspaceKey("alpha", "TASK-1")) == null);
        } finally {
            a.close();
            b.close();
        }
    }

    private static final class Server implements AutoCloseable {
        final LettuceConnectionFactory connections;
        final RedisMessageListenerContainer listeners;
        final BaobabSiteEvents events;

        Server(BaobabSharedStoreConfiguration.WithRedis config, BaobabRedisProperties properties) throws Exception {
            connections = config.baobabRedisConnectionFactory(properties);
            connections.afterPropertiesSet();
            connections.start();
            listeners = config.baobabRedisListeners(connections);
            listeners.afterPropertiesSet();
            listeners.start();
            events = new BaobabSiteEvents(config.baobabSiteEventTransport(new StringRedisTemplate(connections), listeners, properties));
        }

        @Override
        public void close() throws Exception {
            listeners.stop();
            listeners.destroy();
            connections.destroy();
        }
    }
}
