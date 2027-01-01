package com.baobab.server.shared;

import com.baobab.core.cache.BaobabSharedCaches;
import com.baobab.core.cache.SiteWideCacheManager;
import com.baobab.core.coalesce.BaobabCoalescing;
import com.baobab.core.counter.BaobabCounters;
import com.baobab.core.ephemeral.BaobabEphemeral;
import com.baobab.core.exception.BaobabPermissionDeniedException;
import com.baobab.core.idempotency.BaobabIdempotencies;
import com.baobab.core.limit.BaobabLimits;
import com.baobab.core.presence.BaobabPresence;
import com.baobab.core.progress.BaobabProgressTracker;
import com.baobab.core.ranking.BaobabRankings;
import com.baobab.core.realtime.RealtimeService;
import com.baobab.core.redis.BaobabRedisApps;
import com.baobab.core.security.BaobabSecretKeys;
import com.baobab.core.security.BaobabSecurityService;
import com.baobab.core.security.TenantContext;
import com.baobab.core.siteevent.BaobabSiteEvents;
import com.baobab.core.siteevent.MemorySiteEventTransport;
import com.baobab.core.siteevent.SiteEventTransport;
import com.baobab.core.stream.BaobabStreams;
import com.baobab.core.unique.BaobabUniques;
import com.baobab.core.utils.BaobabConstants;
import java.io.IOException;
import java.net.InetAddress;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.util.Objects;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.cache.CacheManager;
import org.springframework.context.event.EventListener;
import org.springframework.core.env.Environment;
import org.springframework.data.redis.listener.RedisMessageListenerContainer;
import com.baobab.core.exception.BaobabConfigurationException;
import com.baobab.core.lock.BaobabLocks;
import com.baobab.core.shared.BaobabSharedStore;
import com.baobab.core.shared.MemorySharedStore;
import com.baobab.core.shared.SharedLimits;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.health.contributor.Health;
import org.springframework.boot.health.contributor.HealthIndicator;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.connection.RedisConfiguration;
import org.springframework.data.redis.connection.RedisConnection;
import org.springframework.data.redis.connection.lettuce.LettuceClientConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;

/**
 * The shared store: Redis when {@code baobab.redis.enabled} (the default), memory on this server otherwise. A server
 * set to use Redis does not start without it, so several servers never quietly keep separate caches and locks.
 */
@Configuration
@EnableConfigurationProperties(BaobabRedisProperties.class)
public class BaobabSharedStoreConfiguration {

    private static final Logger log = LoggerFactory.getLogger(BaobabSharedStoreConfiguration.class);

    /**
     * The servers running this site; it joins when the server is ready (refusing a different site key), reports every
     * 20 seconds, and leaves on a clean stop.
     */
    @Bean(destroyMethod = "stop")
    public ServerRoster baobabServerRoster(BaobabSharedStore store, BaobabSharedCaches caches,
            ObjectProvider<BaobabSecretKeys> keys,
            ObjectProvider<BaobabSecurityService> security,
            Environment environment) {
        String provider = environment.getProperty("baobab.files.storage-provider", BaobabConstants.FileStorage.DEFAULT_PROVIDER);
        Path files = BaobabConstants.FileStorage.DEFAULT_PROVIDER.equals(provider.trim())
                ? Path.of(environment.getProperty("baobab.files.root-path", ".baobab/files")) : null;
        String version = Objects.requireNonNullElse(ServerRoster.class.getPackage().getImplementationVersion(), "unknown");
        String host;
        try {
            host = InetAddress.getLocalHost().getHostName();
        } catch (IOException unknown) {
            host = Objects.requireNonNullElse(System.getenv("HOSTNAME"), "unknown");
        }
        return new ServerRoster(store,
                () -> { var source = keys.getIfAvailable(); return source == null ? null : source.current().map(BaobabSecretKeys.Key::id).orElse(null); },
                files, environment.getProperty("baobab.scheduling.enabled", Boolean.class, true), version, host,
                environment.getProperty("server.port", Integer.class, 8080), Clock.systemUTC(),
                () -> requireMainManager(security.getObject()))
                .caches(caches::uses, caches::clear);
    }

    private static void requireMainManager(BaobabSecurityService security) {
        var snapshot = security.currentSnapshot();
        if (snapshot.systemMode()) return;
        if (!snapshot.roles().contains(BaobabSecurityService.ROLE_SYSTEM_MANAGER)
                || !BaobabConstants.DEFAULT_TENANT.equals(TenantContext.requireTenantId())) {
            throw new BaobabPermissionDeniedException("Only a System Manager of the main workspace can see the servers: they run every workspace.");
        }
    }

    @EventListener(ApplicationReadyEvent.class)
    public void joinServers(ApplicationReadyEvent ready) {
        ready.getApplicationContext().getBean(ServerRoster.class).start();
    }

    @Bean
    public SharedLimits baobabSharedLimits(BaobabRedisProperties properties) {
        return new SharedLimits((int) Math.min(Integer.MAX_VALUE, properties.maxValueSize().toBytes()), properties.maxTtl());
    }

    @Bean
    public BaobabSharedCaches baobabSharedCaches(BaobabSharedStore store, SharedLimits limits) {
        return new BaobabSharedCaches(store, limits);
    }

    @Bean
    public BaobabSiteEvents baobabSiteEvents(SiteEventTransport transport) {
        return new BaobabSiteEvents(transport);
    }

    @Bean
    public BaobabEphemeral baobabEphemeral(BaobabSharedStore store) {
        return new BaobabEphemeral(store);
    }

    @Bean
    public BaobabRankings baobabRankings(BaobabSharedStore store) {
        return new BaobabRankings(store);
    }

    @Bean
    public BaobabUniques baobabUniques(BaobabSharedStore store) {
        return new BaobabUniques(store);
    }

    @Bean
    public BaobabRedisApps baobabRedisApps(ObjectProvider<StringRedisTemplate> redis,
                                                                BaobabRedisProperties properties) {
        var scripts = ScopedRedis.scriptCache();
        String prefix = properties.keyPrefix() + ':';
        return app -> new ScopedRedis(redis.getIfAvailable(), prefix, app, null, scripts);
    }

    @Bean(destroyMethod = "close")
    public BaobabCoalescing baobabCoalescing(BaobabSharedStore store) {
        return new BaobabCoalescing(store);
    }

    @Bean(destroyMethod = "close")
    public BaobabStreams baobabStreams(BaobabSharedStore store) {
        return new BaobabStreams(store);
    }

    @Bean
    static CachedMethods baobabCachedMethods(ObjectProvider<BaobabSharedCaches> caches) {
        return new CachedMethods(caches);
    }

    @Bean
    static StreamMethods baobabStreamMethods(ObjectProvider<BaobabStreams> streams) {
        return new StreamMethods(streams);
    }

    @Bean
    static BeanPostProcessor baobabSiteEventMethods(ObjectProvider<BaobabSiteEvents> events) {
        return new SiteEventMethods(events);
    }

    /** The framework's caches stay on each server; their evictions and clears are repeated on every server. */
    @Bean
    static BeanPostProcessor baobabSiteWideCaches(ObjectProvider<BaobabSiteEvents> events) {
        return new BeanPostProcessor() {
            @Override
            public Object postProcessAfterInitialization(Object bean, String beanName) {
                return bean instanceof CacheManager manager && !(bean instanceof SiteWideCacheManager)
                        ? new SiteWideCacheManager(manager, events.getObject()) : bean;
            }
        };
    }

    @Bean
    public BaobabIdempotencies baobabIdempotencies(BaobabSharedStore store, SharedLimits limits) {
        return new BaobabIdempotencies(store, limits);
    }

    /** After Spring Security (order -100), so the person and workspace are known. */
    @Bean
    public org.springframework.boot.web.servlet.FilterRegistrationBean<IdempotencyFilter> baobabIdempotencyFilter(
            BaobabIdempotencies idempotencies,
            @Value("${baobab.api.idempotency-hours:24}") long hours) {
        var registration = new org.springframework.boot.web.servlet.FilterRegistrationBean<>(
                new IdempotencyFilter(idempotencies, Duration.ofHours(Math.max(1, Math.min(hours, 168)))));
        registration.addUrlPatterns("/api/*");
        registration.setOrder(-90);
        return registration;
    }

    @Bean
    public BaobabPresence baobabPresence(BaobabSharedStore store,
            ObjectProvider<RealtimeService> realtime) {
        return new BaobabPresence(store, realtime.getIfAvailable());
    }

    @Bean
    public BaobabProgressTracker baobabProgressTracker(BaobabSharedStore store,
            ObjectProvider<RealtimeService> realtime) {
        return new BaobabProgressTracker(store, realtime.getIfAvailable());
    }

    @Bean
    public BaobabCounters baobabCounters(BaobabSharedStore store, SharedLimits limits) {
        return new BaobabCounters(store, limits);
    }

    @Bean
    public BaobabLimits baobabLimits(BaobabSharedStore store) {
        return new BaobabLimits(store);
    }

    @Bean
    public BaobabLocks baobabLocks(BaobabSharedStore store, SharedLimits limits) {
        return new BaobabLocks(store, limits);
    }

    @Configuration
    @ConditionalOnProperty(prefix = "baobab.redis", name = "enabled", havingValue = "true", matchIfMissing = true)
    static class WithRedis {

        @Bean
        public LettuceConnectionFactory baobabRedisConnectionFactory(BaobabRedisProperties properties) {
            RedisConfiguration server;
            try {
                server = LettuceConnectionFactory.createRedisConfiguration(properties.url());
            } catch (RuntimeException invalid) {
                throw new BaobabConfigurationException("baobab.redis.url is not a valid Redis address (redis://host:port, or redis-sentinel://host:port,host:port/0#name).", invalid);
            }
            LettuceClientConfiguration client = LettuceClientConfiguration.builder()
                    .commandTimeout(properties.timeout())
                    .clientName("baobab")
                    .build();
            return new LettuceConnectionFactory(server, client);
        }

        @Bean
        public StringRedisTemplate baobabRedisTemplate(LettuceConnectionFactory connections) {
            return new StringRedisTemplate(connections);
        }

        @Bean
        public BaobabSharedStore baobabSharedStore(StringRedisTemplate redis, LettuceConnectionFactory connections,
                                                   BaobabRedisProperties properties) {
            try (RedisConnection connection = connections.getConnection()) {
                connection.ping();
            } catch (RuntimeException unreachable) {
                if (refusedSignIn(unreachable)) {
                    throw new BaobabConfigurationException("Redis at " + safe(properties.url()) + " refused the sign-in. Put its "
                            + "password in BAOBAB_REDIS_URL: redis://:PASSWORD@host:port, or redis://USER:PASSWORD@host:port.",
                            unreachable);
                }
                throw new BaobabConfigurationException("Redis is not reachable at " + safe(properties.url()) + ". Start Redis, "
                        + "point BAOBAB_REDIS_URL at it, or set BAOBAB_REDIS_ENABLED=false for a single local server.", unreachable);
            }
            log.info("Shared caches and locks use Redis at {}", safe(properties.url()));
            return new RedisSharedStore(redis, properties.keyPrefix());
        }

        @Bean
        public RedisMessageListenerContainer baobabRedisListeners(LettuceConnectionFactory connections) {
            RedisMessageListenerContainer listeners = new RedisMessageListenerContainer();
            listeners.setConnectionFactory(connections);
            return listeners;
        }

        @Bean
        public SiteEventTransport baobabSiteEventTransport(StringRedisTemplate redis,
                @Qualifier("baobabRedisListeners") RedisMessageListenerContainer listeners,
                                                           BaobabRedisProperties properties) {
            return new RedisSiteEventTransport(redis, listeners, properties.keyPrefix());
        }

        @Bean
        public HealthIndicator redisHealthIndicator(LettuceConnectionFactory connections) {
            return () -> {
                try (RedisConnection connection = connections.getConnection()) {
                    connection.ping();
                    return Health.up().build();
                } catch (RuntimeException down) {
                    return Health.down().withDetail("error", down.getClass().getSimpleName()).build();
                }
            };
        }
    }

    @Configuration
    @ConditionalOnProperty(prefix = "baobab.redis", name = "enabled", havingValue = "false")
    static class WithoutRedis {

        @Bean
        public BaobabSharedStore baobabSharedStore(BaobabRedisProperties properties) {
            log.warn("Redis is off: shared caches and locks live in this server's memory only. "
                    + "Never run more than one server like this.");
            return new MemorySharedStore(properties.memoryMaxEntries());
        }

        @Bean
        public SiteEventTransport baobabSiteEventTransport() {
            return new MemorySiteEventTransport();
        }
    }

    /** True when Redis answered but wants a password, or a different one. */
    static boolean refusedSignIn(Throwable failure) {
        for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
            String message = cause.getMessage();
            if (message != null && (message.contains("NOAUTH") || message.contains("WRONGPASS"))) return true;
        }
        return false;
    }

    /** The address without its password, for logs and messages. */
    static String safe(String url) {
        return url.replaceFirst("//[^@/]*@", "//***@");
    }
}
