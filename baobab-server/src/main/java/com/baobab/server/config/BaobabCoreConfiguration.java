package com.baobab.server.config;

import com.baobab.core.exception.BaobabConfigurationException;
import com.baobab.core.generator.BaobabSchema;
import com.baobab.core.generator.BaobabSourceWrites;
import com.baobab.core.siteevent.BaobabSiteEvents;
import com.baobab.server.ai.BaobabAiProperties;
import com.baobab.server.branding.BaobabBrandingProperties;
import com.baobab.server.realtime.SiteWideRealtimePublisher;
import com.baobab.server.realtime.StompRealtimePublisher;
import freemarker.template.TemplateExceptionHandler;
import java.sql.SQLException;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import com.baobab.core.controller.ControllerRegistry;
import com.baobab.core.generator.BaobabGeneratorService;
import com.baobab.core.generator.BaobabMigrationService;
import com.baobab.core.hooks.AsyncHookDispatcher;
import com.baobab.core.hooks.HookManager;
import com.baobab.core.metadata.BResourceRegistry;
import com.baobab.core.metadata.InMemoryBResourceRegistry;
import com.baobab.core.metrics.BaobabMetrics;
import com.baobab.core.metrics.InMemoryBaobabMetrics;
import io.micrometer.core.instrument.MeterRegistry;
import com.baobab.core.module.BaobabAppRegistry;
import com.baobab.core.module.InMemoryBaobabAppRegistry;
import com.baobab.core.naming.InMemorySequenceValueStore;
import com.baobab.core.naming.JdbcSequenceValueStore;
import com.baobab.core.naming.NamingService;
import com.baobab.core.naming.SequenceValueStore;
import com.baobab.core.persistence.BaobabDB;
import com.baobab.core.persistence.BaobabListQueryPlanner;
import com.baobab.core.persistence.BaobabSqlDialect;
import com.baobab.core.persistence.DocumentPersistenceAdapter;
import com.baobab.core.persistence.DocumentPersistenceAdapterRegistry;
import com.baobab.core.persistence.FrameworkJdbcPersistenceAdapter;
import com.baobab.core.realtime.NoOpRealtimePublisher;
import com.baobab.core.realtime.BaobabRealtimeListener;
import com.baobab.core.realtime.BaobabRealtimeListenerDispatcher;
import com.baobab.core.realtime.RealtimePublisher;
import com.baobab.core.realtime.RealtimeService;
import com.baobab.core.schema.BaobabExtractedSchemaMapper;
import com.baobab.core.document.BaobabDocument;
import com.baobab.core.service.DocumentService;
import com.baobab.core.service.GenericDocumentService;
import com.baobab.server.authoring.BaobabDocumentAuthoringStore;
import com.baobab.server.authoring.InMemoryBaobabDocumentAuthoringStore;
import com.baobab.core.files.BaobabFileStorageProvider;
import com.baobab.server.files.BaobabFileStorageProviderRegistry;
import com.baobab.server.files.FilesystemBaobabFileStorageProvider;
import org.springframework.context.annotation.Primary;
import tools.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;
import com.zaxxer.hikari.HikariDataSource;
import org.springframework.jdbc.datasource.LazyConnectionDataSourceProxy;
import org.springframework.messaging.simp.SimpMessagingTemplate;

import javax.sql.DataSource;
import java.sql.Connection;
import java.time.Clock;
import java.util.List;

@Configuration
@EnableConfigurationProperties({
        BaobabDataSourceProperties.class,
        BaobabFileStorageProperties.class,
        BaobabRuntimeProperties.class,
        BaobabRequestLoggingProperties.class,
        BaobabBootstrapProperties.class,
        BaobabExceptionLogProperties.class,
        BaobabBrandingProperties.class,
        BaobabAiProperties.class
})
public class BaobabCoreConfiguration {

    @Bean
    public BResourceRegistry bResourceRegistry() {
        return new InMemoryBResourceRegistry();
    }

    @Bean
    public BaobabExtractedSchemaMapper baobabExtractedSchemaMapper() {
        return new BaobabExtractedSchemaMapper();
    }

    @Bean
    public BaobabDocumentAuthoringStore baobabDocumentAuthoringStore() {
        return new InMemoryBaobabDocumentAuthoringStore();
    }

    @Bean
    public BaobabAppRegistry baobabAppRegistry() {
        return new InMemoryBaobabAppRegistry();
    }

    @Bean
    public BaobabListQueryPlanner baobabListQueryPlanner(
            BResourceRegistry resourceRegistry,
            ObjectProvider<DataSource> dataSourceProvider) {
        return new BaobabListQueryPlanner(resourceRegistry, resolveSqlDialect(dataSourceProvider.getIfAvailable()));
    }

    @Bean
    public HookManager hookManager(ObjectProvider<AsyncHookDispatcher> asyncHookDispatcher, BaobabMetrics baobabMetrics) {
        return new HookManager(asyncHookDispatcher.getIfAvailable(), baobabMetrics);
    }

    @Bean
    public BaobabMetrics baobabMetrics(ObjectProvider<MeterRegistry> meterRegistry) {
        MeterRegistry registry = meterRegistry.getIfAvailable();
        return registry == null ? new InMemoryBaobabMetrics() : new MicrometerBaobabMetrics(registry);
    }

    @Bean
    public BaobabLogOriginResolver baobabLogOriginResolver(
            BResourceRegistry resourceRegistry,
            BaobabAppRegistry appRegistry) {
        return new BaobabLogOriginResolver(resourceRegistry, appRegistry);
    }

    @Bean
    public BaobabRequestLoggingFilter baobabRequestLoggingFilter(
            BaobabRequestLoggingProperties properties,
            BaobabLogOriginResolver logOriginResolver) {
        return new BaobabRequestLoggingFilter(properties, logOriginResolver);
    }

    @Bean
    public BaobabWorkspaceLocator baobabWorkspaceLocator(BaobabBootstrapProperties properties) {
        return new BaobabWorkspaceLocator(properties);
    }

    @Bean
    public BaobabSourceWrites baobabSourceWrites(BaobabWorkspaceLocator workspaceLocator) {
        return new WorkspaceSourceWrites(workspaceLocator);
    }

    @Bean
    public ControllerRegistry controllerRegistry() {
        return new ControllerRegistry();
    }

    @Bean
    public SequenceValueStore sequenceValueStore(ObjectProvider<JdbcTemplate> jdbcTemplateProvider) {
        JdbcTemplate jdbcTemplate = jdbcTemplateProvider.getIfAvailable();
        if (jdbcTemplate != null) {
            return new JdbcSequenceValueStore(jdbcTemplate);
        }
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
    public RealtimePublisher realtimePublisher(ObjectProvider<SimpMessagingTemplate> messagingTemplateProvider,
                                               ObjectProvider<BaobabSiteEvents> siteEvents) {
        SimpMessagingTemplate messagingTemplate = messagingTemplateProvider.getIfAvailable();
        if (messagingTemplate == null) {
            return new NoOpRealtimePublisher();
        }
        RealtimePublisher local = new StompRealtimePublisher(messagingTemplate);
        BaobabSiteEvents events = siteEvents.getIfAvailable();
        return events == null ? local : new SiteWideRealtimePublisher(local, events);
    }

    @Bean
    public RealtimeService realtimeService(
            RealtimePublisher realtimePublisher,
            ObjectProvider<ApplicationEventPublisher> applicationEventPublisher) {
        return new RealtimeService(realtimePublisher, applicationEventPublisher.getIfAvailable());
    }

    @Bean
    public BaobabRealtimeListenerDispatcher baobabRealtimeListenerDispatcher(
            ObjectProvider<List<BaobabRealtimeListener>> listeners) {
        return new BaobabRealtimeListenerDispatcher(listeners.getIfAvailable(List::of));
    }

    @Bean
    @ConditionalOnProperty(prefix = "baobab.datasource", name = "url")
    @ConditionalOnMissingBean(DataSource.class)
    @Primary
    public DataSource baobabDataSource(@Qualifier("baobabConnectionPool") DataSource pool) {
        // A transaction takes a connection at its first statement, not while it waits for something else.
        return new LazyConnectionDataSourceProxy(pool);
    }

    @Bean(defaultCandidate = false)
    @ConditionalOnBean(name = "baobabDataSource")
    @Qualifier("baobabConnectionPool")
    public HikariDataSource baobabConnectionPool(BaobabDataSourceProperties properties, BaobabWorkspaceLocator workspaceLocator) {
        HikariDataSource dataSource = new HikariDataSource();
        dataSource.setPoolName("BaobabPool");
        dataSource.setJdbcUrl(workspaceLocator.resolveJdbcUrl(properties.getUrl()));
        dataSource.setMaximumPoolSize(properties.getMaximumPoolSize());
        dataSource.setMinimumIdle(properties.getMinimumIdle());
        dataSource.setConnectionTimeout(properties.getConnectionTimeoutMs());
        dataSource.setUsername(properties.getUsername());
        dataSource.setPassword(properties.getPassword());
        if (properties.getDriverClassName() != null && !properties.getDriverClassName().isBlank()) {
            dataSource.setDriverClassName(properties.getDriverClassName());
        }
        if (dataSource.getJdbcUrl() != null && dataSource.getJdbcUrl().startsWith("jdbc:postgresql:")) {
            // The database's own views of sessions and slow statements say which are Baobab's.
            dataSource.addDataSourceProperty("ApplicationName", "baobab");
            // An optional limit on any one statement of Baobab's own (off by default: index builds and exports can be long).
            String timeout = properties.getStatementTimeout();
            if (timeout != null && !timeout.isBlank() && !"0".equals(timeout.trim())) {
                if (!timeout.trim().matches("[0-9]+(ms|s|min|h)?")) {
                    throw new BaobabConfigurationException("baobab.datasource.statement-timeout is a duration such as 15min.");
                }
                dataSource.addDataSourceProperty("options", "-c statement_timeout=" + timeout.trim());
            }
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
            BaobabListQueryPlanner baobabListQueryPlanner,
            BResourceRegistry resourceRegistry,
            BaobabMetrics baobabMetrics) {
        return new BaobabDB(jdbcTemplate, objectMapper, baobabListQueryPlanner, resourceRegistry, baobabMetrics);
    }

    @Bean
    @ConditionalOnMissingBean(BaobabDB.class)
    public BaobabDB planningBaobabDB(
            ObjectMapper objectMapper,
            BaobabListQueryPlanner baobabListQueryPlanner,
            BaobabMetrics baobabMetrics) {
        return new BaobabDB(objectMapper, baobabListQueryPlanner, baobabMetrics);
    }

    @Bean
    public DocumentPersistenceAdapter frameworkJdbcPersistenceAdapter(BaobabDB baobabDB) {
        return new FrameworkJdbcPersistenceAdapter(baobabDB);
    }

    @Bean
    public DocumentPersistenceAdapterRegistry documentPersistenceAdapterRegistry(
            ObjectProvider<List<DocumentPersistenceAdapter>> adapters) {
        return new DocumentPersistenceAdapterRegistry(adapters.getIfAvailable(List::of));
    }

    @Bean
    public BaobabFileStorageProvider filesystemBaobabFileStorageProvider(
            BaobabFileStorageProperties properties,
            BaobabWorkspaceLocator workspaceLocator) {
        return new FilesystemBaobabFileStorageProvider(workspaceLocator.filesRoot(properties.getRootPath()));
    }

    @Bean
    public BaobabFileStorageProviderRegistry baobabFileStorageProviderRegistry(
            ObjectProvider<List<BaobabFileStorageProvider>> providers, BaobabFileStorageProperties properties) {
        return new BaobabFileStorageProviderRegistry(providers.getIfAvailable(List::of), properties.getStorageProvider());
    }

    @Bean
    @ConditionalOnMissingBean(GenericDocumentService.class)
    public GenericDocumentService documentService(
            BaobabDB baobabDB,
            BResourceRegistry resourceRegistry) {
        return new GenericDocumentService(baobabDB, resourceRegistry);
    }

    @Bean
    public freemarker.template.Configuration freemarkerConfig() {
        freemarker.template.Configuration cfg = new freemarker.template.Configuration(
                freemarker.template.Configuration.VERSION_2_3_32);
        cfg.setClassForTemplateLoading(this.getClass(), "/templates");
        cfg.setDefaultEncoding("UTF-8");
        cfg.setTemplateExceptionHandler(TemplateExceptionHandler.RETHROW_HANDLER);
        cfg.setLogTemplateExceptions(false);
        cfg.setWrapUncheckedExceptions(true);
        cfg.setFallbackOnNullLoopVariable(false);
        return cfg;
    }

    @Bean
    public BaobabMigrationService baobabMigrationService(DataSource dataSource,
            @Value("${baobab.schema.skip-unchanged:true}") boolean skipUnchanged) {
        return new BaobabMigrationService(dataSource, skipUnchanged);
    }

    @Bean
    public BaobabGeneratorService baobabGeneratorService(
            freemarker.template.Configuration freemarkerConfig,
            BaobabMigrationService migrationService,
            BResourceRegistry resourceRegistry) {
        return new BaobabGeneratorService(freemarkerConfig, migrationService, resourceRegistry);
    }

    @Bean
    public BaobabSchema baobabSchema(BResourceRegistry resourceRegistry,
            BaobabGeneratorService generatorService, BaobabMigrationService migrationService) {
        return new BaobabSchema(resourceRegistry, generatorService, migrationService);
    }

    private BaobabSqlDialect resolveSqlDialect(DataSource dataSource) {
        if (dataSource == null) {
            return BaobabSqlDialect.POSTGRESQL;
        }
        try (Connection connection = dataSource.getConnection()) {
            BaobabSqlDialect dialect = BaobabSqlDialect.fromShortName(connection.getMetaData().getDatabaseProductName());
            try {
                dialect.prepare(connection);
            } catch (SQLException unprepared) {
                LoggerFactory.getLogger(BaobabCoreConfiguration.class)
                        .warn("Could not prepare the {} database; filters on JSON-stored fields may fail", dialect, unprepared);
            }
            return dialect;
        } catch (Exception exception) {
            return BaobabSqlDialect.POSTGRESQL;
        }
    }
}
