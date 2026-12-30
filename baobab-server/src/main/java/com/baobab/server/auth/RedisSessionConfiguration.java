package com.baobab.server.auth;

import com.baobab.server.shared.BaobabRedisProperties;
import java.time.Duration;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.BeanClassLoaderAware;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.serializer.JdkSerializationRedisSerializer;
import org.springframework.data.redis.serializer.RedisSerializer;
import org.springframework.data.redis.serializer.SerializationException;
import org.springframework.session.config.SessionRepositoryCustomizer;
import org.springframework.session.data.redis.RedisIndexedSessionRepository;
import org.springframework.session.data.redis.config.ConfigureRedisAction;
import org.springframework.session.data.redis.config.annotation.web.http.EnableRedisIndexedHttpSession;

/**
 * Sessions in Redis when Redis is on: every server knows them, a restart does not end them, and the database is spared
 * a write on every request. Indexed by user, so a person's sessions can still be ended on every server at once. Without
 * Redis, {@link BaobabSessionConfiguration} keeps them in the database.
 */
@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(prefix = "baobab.redis", name = "enabled", havingValue = "true", matchIfMissing = true)
@EnableRedisIndexedHttpSession
@Slf4j
public class RedisSessionConfiguration implements BeanClassLoaderAware {

    private ClassLoader classLoader = RedisSessionConfiguration.class.getClassLoader();

    @Override
    public void setBeanClassLoader(ClassLoader classLoader) {
        this.classLoader = classLoader;
    }

    /** Leaves the Redis server's settings alone: managed Redis services refuse CONFIG, and nothing here needs it. */
    @Bean
    public ConfigureRedisAction configureRedisAction() {
        return ConfigureRedisAction.NO_OP;
    }

    @Bean
    public SessionRepositoryCustomizer<RedisIndexedSessionRepository> baobabRedisSessions(BaobabRedisProperties redis,
            @Value("${spring.session.timeout:15m}") Duration timeout) {
        return repository -> {
            repository.setRedisKeyNamespace(redis.keyPrefix() + ":session");
            repository.setDefaultMaxInactiveInterval(timeout);
        };
    }

    /** Java serialization, as in the database, except that what an older version wrote and this one cannot read counts as signed out. */
    @Bean(name = "springSessionDefaultRedisSerializer")
    public RedisSerializer<Object> springSessionDefaultRedisSerializer() {
        JdkSerializationRedisSerializer java = new JdkSerializationRedisSerializer(classLoader);
        return new RedisSerializer<>() {
            @Override
            public byte[] serialize(Object value) {
                return java.serialize(value);
            }

            @Override
            public Object deserialize(byte[] bytes) {
                try {
                    return java.deserialize(bytes);
                } catch (SerializationException unreadable) {
                    log.info("A stored session value could not be read; its user signs in again");
                    return null;
                }
            }
        };
    }
}
