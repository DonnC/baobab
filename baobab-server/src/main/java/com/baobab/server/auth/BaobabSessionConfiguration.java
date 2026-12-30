package com.baobab.server.auth;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.BeanClassLoaderAware;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.convert.ConversionService;
import org.springframework.core.convert.support.GenericConversionService;
import org.springframework.core.serializer.support.DeserializingConverter;
import org.springframework.core.serializer.support.SerializationFailedException;
import org.springframework.core.serializer.support.SerializingConverter;
import org.springframework.session.config.SessionRepositoryCustomizer;
import org.springframework.session.jdbc.JdbcIndexedSessionRepository;
import org.springframework.session.web.http.HttpSessionIdResolver;

import javax.sql.DataSource;

/** Sessions are Spring's: in Redis when it is on ({@link RedisSessionConfiguration}), otherwise in the database, so every server knows them and a restart does not end them. */
@Configuration
@EnableConfigurationProperties(BaobabSessionProperties.class)
@Slf4j
public class BaobabSessionConfiguration implements BeanClassLoaderAware {

    private ClassLoader classLoader = BaobabSessionConfiguration.class.getClassLoader();

    @Override
    public void setBeanClassLoader(ClassLoader classLoader) {
        this.classLoader = classLoader;
    }

    @Bean
    public HttpSessionIdResolver httpSessionIdResolver(BaobabSessionProperties properties) {
        return new BaobabSessionIdResolver(properties.maxLifetime());
    }

    @Bean
    public SignInSchema signInSchema(DataSource dataSource) {
        return new SignInSchema(dataSource);
    }

    /** Asking for the schema here creates the tables before the session repository uses them. */
    @Bean
    public SessionRepositoryCustomizer<JdbcIndexedSessionRepository> baobabSessions(SignInSchema schema) {
        return repository -> { };
    }

    /** Spring's own format, except that what an older version wrote and this one cannot read counts as signed out. */
    @Bean
    public ConversionService springSessionConversionService() {
        GenericConversionService conversion = new GenericConversionService();
        DeserializingConverter reader = new DeserializingConverter(classLoader);
        conversion.addConverter(Object.class, byte[].class, new SerializingConverter());
        conversion.addConverter(byte[].class, Object.class, bytes -> {
            try {
                return reader.convert(bytes);
            } catch (SerializationFailedException unreadable) {
                log.info("A stored session value could not be read; its user signs in again");
                return null;
            }
        });
        return conversion;
    }
}
