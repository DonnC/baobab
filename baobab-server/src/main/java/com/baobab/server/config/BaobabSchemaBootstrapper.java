package com.baobab.server.config;

import com.baobab.core.generator.BaobabGeneratorService;
import com.baobab.core.metadata.BResourceDefinition;
import com.baobab.core.metadata.BResourceRegistry;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;

/**
 * Synchronizes runtime database schema from loaded Baobab metadata at startup.
 */
@Component
@Order(200)
@Slf4j
public class BaobabSchemaBootstrapper implements ApplicationRunner {

    private final BResourceRegistry resourceRegistry;
    private final BaobabGeneratorService generatorService;
    private final boolean enabled;
    private final Path workspaceRoot;
    private com.baobab.core.persistence.BaobabDB database;

    private com.baobab.core.generator.BaobabMigrationService migrations;
    @Value("${baobab.schema.stale-lock-minutes:30}")
    private long staleLockMinutes = 30;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setDatabase(com.baobab.core.persistence.BaobabDB database) {
        this.database = database;
    }

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setMigrations(com.baobab.core.generator.BaobabMigrationService migrations) {
        this.migrations = migrations;
    }

    public BaobabSchemaBootstrapper(
            BResourceRegistry resourceRegistry,
            BaobabGeneratorService generatorService,
            BaobabWorkspaceLocator workspaceLocator,
            @Value("${baobab.bootstrap.schema-sync-enabled:true}") boolean enabled,
            @Value("${baobab.bootstrap.workspace:.baobab/runtime-schema}") String workspaceRoot) {
        this.resourceRegistry = resourceRegistry;
        this.generatorService = generatorService;
        this.enabled = enabled;
        this.workspaceRoot = workspaceLocator.runtimeSchemaRoot(workspaceRoot);
    }

    @Override
    public void run(ApplicationArguments args) {
        if (!enabled) {
            log.info("Runtime schema bootstrap is disabled.");
            return;
        }
        syncAllSchemas();
    }

    public void syncAllSchemas() {
        List<BResourceDefinition> definitions = resourceRegistry.listAll().stream()
                .sorted(Comparator.comparing(BResourceDefinition::resourceName))
                .toList();

        Path prepareRoot = workspaceRoot.resolve("prepare");
        Path relationsRoot = workspaceRoot.resolve("relations");

        if (migrations != null) {
            // A start killed mid-sync can leave the migration lock held and an index half built.
            migrations.releaseStaleLock(staleLockMinutes);
            migrations.dropInvalidIndexes();
        }
        long started = System.nanoTime();
        int changed = 0;
        for (BResourceDefinition definition : definitions) {
            if (generatorService.syncSchema(definition, prepareRoot,
                    BaobabGeneratorService.SchemaSyncOptions.runtimePrepare())) {
                changed++;
            }
        }
        for (BResourceDefinition definition : definitions) {
            if (generatorService.syncSchema(definition, relationsRoot,
                    BaobabGeneratorService.SchemaSyncOptions.runtimeRelations())) {
                changed++;
            }
        }
        if (database != null) {
            for (BResourceDefinition definition : definitions) {
                if (definition.single() && !definition.virtualDocument() && definition.persistenceAdapter() == null) {
                    database.adoptSingleRecord(definition);
                }
            }
        }
        log.info("Runtime schema for {} documents: {} of {} changelogs needed applying ({} ms)",
                definitions.size(), changed, definitions.size() * 2, (System.nanoTime() - started) / 1_000_000);
    }
}
