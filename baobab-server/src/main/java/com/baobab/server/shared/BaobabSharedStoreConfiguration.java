package com.baobab.server.shared;

import com.baobab.core.cache.BaobabSharedCaches;
import com.baobab.core.cache.SiteWideCacheManager;
import com.baobab.core.siteevent.BaobabSiteEvents;
import com.baobab.core.siteevent.MemorySiteEventTransport;
import com.baobab.core.siteevent.SiteEventTransport;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.cache.CacheManager;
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
            org.springframework.beans.factory.ObjectProvider<com.baobab.core.security.BaobabSecretKeys> keys,
            org.springframework.beans.factory.ObjectProvider<com.baobab.core.security.BaobabSecurityService> security,
            org.springframework.core.env.Environment environment) {
        String provider = environment.getProperty("baobab.files.storage-provider", com.baobab.core.utils.BaobabConstants.FileStorage.DEFAULT_PROVIDER);
        java.nio.file.Path files = com.baobab.core.utils.BaobabConstants.FileStorage.DEFAULT_PROVIDER.equals(provider.trim())
                ? java.nio.file.Path.of(environment.getProperty("baobab.files.root-path", ".baobab/files")) : null;
        String version = java.util.Objects.requireNonNullElse(ServerRoster.class.getPackage().getImplementationVersion(), "unknown");
        String host;
        try {
            host = java.net.InetAddress.getLocalHost().getHostName();
        } catch (java.io.IOException unknown) {
            host = java.util.Objects.requireNonNullElse(System.getenv("HOSTNAME"), "unknown");
        }
        return new ServerRoster(store,
                () -> { var source = keys.getIfAvailable(); return source == null ? null : source.current().map(com.baobab.core.security.BaobabSecretKeys.Key::id).orElse(null); },
                files, environment.getProperty("baobab.scheduling.enabled", Boolean.class, true), version, host,
                environment.getProperty("server.port", Integer.class, 8080), java.time.Clock.systemUTC(),
                () -> requireMainManager(security.getObject()))
                .caches(caches::uses, caches::clear);
    }

    private static void requireMainManager(com.baobab.core.security.BaobabSecurityService security) {
        var snapshot = security.currentSnapshot();
        if (snapshot.systemMode()) return;
        if (!snapshot.roles().contains(com.baobab.core.security.BaobabSecurityService.ROLE_SYSTEM_MANAGER)
                || !com.baobab.core.utils.BaobabConstants.DEFAULT_TENANT.equals(com.baobab.core.security.TenantContext.requireTenantId())) {
            throw new com.baobab.core.exception.BaobabPermissionDeniedException("Only a System Manager of the main workspace can see the servers: they run every workspace.");
        }
    }

    @org.springframework.context.event.EventListener(org.springframework.boot.context.event.ApplicationReadyEvent.class)
    public void joinServers(org.springframework.boot.context.event.ApplicationReadyEvent ready) {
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
    public com.baobab.core.ephemeral.BaobabEphemeral baobabEphemeral(BaobabSharedStore store) {
        return new com.baobab.core.ephemeral.BaobabEphemeral(store);
    }

    @Bean
    public com.baobab.core.ranking.BaobabRankings baobabRankings(BaobabSharedStore store) {
        return new com.baobab.core.ranking.BaobabRankings(store);
    }

    @Bean
    public com.baobab.core.unique.BaobabUniques baobabUniques(BaobabSharedStore store) {
        return new com.baobab.core.unique.BaobabUniques(store);
    }

    @Bean
    public com.baobab.core.redis.BaobabRedisApps baobabRedisApps(ObjectProvider<org.springframework.data.redis.core.StringRedisTemplate> redis,
                                                                BaobabRedisProperties properties) {
        var scripts = ScopedRedis.scriptCache();
        String prefix = properties.keyPrefix() + ':';
        return app -> new ScopedRedis(redis.getIfAvailable(), prefix, app, null, scripts);
    }

    @Bean(destroyMethod = "close")
    public com.baobab.core.coalesce.BaobabCoalescing baobabCoalescing(BaobabSharedStore store) {
        return new com.baobab.core.coalesce.BaobabCoalescing(store);
    }

    @Bean(destroyMethod = "close")
    public com.baobab.core.stream.BaobabStreams baobabStreams(BaobabSharedStore store) {
        return new com.baobab.core.stream.BaobabStreams(store);
    }

    @Bean
    static CachedMethods baobabCachedMethods(ObjectProvider<com.baobab.core.cache.BaobabSharedCaches> caches) {
        return new CachedMethods(caches);
    }

    @Bean
    static StreamMethods baobabStreamMethods(ObjectProvider<com.baobab.core.stream.BaobabStreams> streams) {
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
    public com.baobab.core.idempotency.BaobabIdempotencies baobabIdempotencies(BaobabSharedStore store, SharedLimits limits) {
        return new com.baobab.core.idempotency.BaobabIdempotencies(store, limits);
    }

    /** After Spring Security (order -100), so the person and workspace are known. */
    @Bean
    public org.springframework.boot.web.servlet.FilterRegistrationBean<IdempotencyFilter> baobabIdempotencyFilter(
            com.baobab.core.idempotency.BaobabIdempotencies idempotencies,
            @org.springframework.beans.factory.annotation.Value("${baobab.api.idempotency-hours:24}") long hours) {
        var registration = new org.springframework.boot.web.servlet.FilterRegistrationBean<>(
                new IdempotencyFilter(idempotencies, java.time.Duration.ofHours(Math.max(1, Math.min(hours, 168)))));
        registration.addUrlPatterns("/api/*");
        registration.setOrder(-90);
        return registration;
    }

    @Bean
    public com.baobab.core.presence.BaobabPresence baobabPresence(BaobabSharedStore store,
            org.springframework.beans.factory.ObjectProvider<com.baobab.core.realtime.RealtimeService> realtime) {
        return new com.baobab.core.presence.BaobabPresence(store, realtime.getIfAvailable());
    }

    @Bean
    public com.baobab.core.progress.BaobabProgressTracker baobabProgressTracker(BaobabSharedStore store,
            org.springframework.beans.factory.ObjectProvider<com.baobab.core.realtime.RealtimeService> realtime) {
        return new com.baobab.core.progress.BaobabProgressTracker(store, realtime.getIfAvailable());
    }

    @Bean
    public com.baobab.core.counter.BaobabCounters baobabCounters(BaobabSharedStore store, SharedLimits limits) {
        return new com.baobab.core.counter.BaobabCounters(store, limits);
    }

    @Bean
    public com.baobab.core.limit.BaobabLimits baobabLimits(BaobabSharedStore store) {
        return new com.baobab.core.limit.BaobabLimits(store);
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
                @org.springframework.beans.factory.annotation.Qualifier("baobabRedisListeners") RedisMessageListenerContainer listeners,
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
