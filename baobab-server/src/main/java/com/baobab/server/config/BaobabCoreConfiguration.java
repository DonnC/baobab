package com.baobab.server.config;

import com.baobab.core.hooks.HookManager;
import com.baobab.core.metadata.BResourceRegistry;
import com.baobab.core.metadata.InMemoryBResourceRegistry;
import com.baobab.core.module.BaobabAppRegistry;
import com.baobab.core.module.InMemoryBaobabAppRegistry;
import com.baobab.core.naming.InMemorySequenceValueStore;
import com.baobab.core.naming.NamingService;
import com.baobab.core.naming.SequenceValueStore;
import com.baobab.core.persistence.BaobabDB;
import com.baobab.core.persistence.BaobabListQueryPlanner;
import com.baobab.core.service.BaseResourceService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import javax.sql.DataSource;
import java.time.Clock;

@Configuration
@EnableConfigurationProperties(BaobabDataSourceProperties.class)
public class BaobabCoreConfiguration {

    @Bean
    public BResourceRegistry bResourceRegistry() {
        return new InMemoryBResourceRegistry();
    }

    @Bean
    public BaobabAppRegistry baobabAppRegistry() {
        return new InMemoryBaobabAppRegistry();
    }

    @Bean
    public BaobabListQueryPlanner baobabListQueryPlanner() {
        return new BaobabListQueryPlanner();
    }

    @Bean
    public HookManager hookManager() {
        return new HookManager();
    }

    @Bean
    public SequenceValueStore sequenceValueStore() {
        return new InMemorySequenceValueStore();
    }

    @Bean
    public Clock clock() {
        return Clock.systemUTC();
    }

    @Bean
    public NamingService namingService(SequenceValueStore sequenceValueStore, Clock clock) {
        return new NamingService(sequenceValueStore, clock);
    }

    @Bean
    @ConditionalOnProperty(prefix = "baobab.datasource", name = "url")
    public DataSource baobabDataSource(BaobabDataSourceProperties properties) {
        DriverManagerDataSource dataSource = new DriverManagerDataSource();
        dataSource.setUrl(properties.getUrl());
        dataSource.setUsername(properties.getUsername());
        dataSource.setPassword(properties.getPassword());
        if (properties.getDriverClassName() != null && !properties.getDriverClassName().isBlank()) {
            dataSource.setDriverClassName(properties.getDriverClassName());
        }
        return dataSource;
    }

    @Bean
    @ConditionalOnBean(DataSource.class)
    public JdbcTemplate jdbcTemplate(DataSource dataSource) {
        return new JdbcTemplate(dataSource);
    }

    @Bean
    @ConditionalOnBean(JdbcTemplate.class)
    public BaobabDB baobabDB(
            JdbcTemplate jdbcTemplate,
            ObjectMapper objectMapper,
            BaobabListQueryPlanner baobabListQueryPlanner
    ) {
        return new BaobabDB(jdbcTemplate, objectMapper, baobabListQueryPlanner);
    }

    @Bean
    @ConditionalOnMissingBean(BaobabDB.class)
    public BaobabDB planningBaobabDB(
            ObjectMapper objectMapper,
            BaobabListQueryPlanner baobabListQueryPlanner
    ) {
        return new BaobabDB(objectMapper, baobabListQueryPlanner);
    }

    @Bean
    public BaseResourceService baseResourceService(
            BResourceRegistry resourceRegistry,
            BaobabListQueryPlanner listQueryPlanner,
            BaobabDB baobabDB,
            NamingService namingService,
            HookManager hookManager,
            Clock clock
    ) {
        return new BaseResourceService(resourceRegistry, listQueryPlanner, baobabDB, namingService, hookManager, clock);
    }
}
