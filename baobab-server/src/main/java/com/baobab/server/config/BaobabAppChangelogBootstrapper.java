package com.baobab.server.config;

import com.baobab.core.generator.BaobabMigrationService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

import java.nio.file.Files;
import java.nio.file.Path;

@Component
@Order(180)
@Slf4j
public class BaobabAppChangelogBootstrapper implements ApplicationRunner {

    private static final String CHANGELOG_DIRECTORY = "src/main/resources/db/changelog/updates";

    private final WorkspaceAppResourceLoader workspaceAppResourceLoader;
    private final BaobabMigrationService migrationService;

    public BaobabAppChangelogBootstrapper(
            WorkspaceAppResourceLoader workspaceAppResourceLoader,
            BaobabMigrationService migrationService) {
        this.workspaceAppResourceLoader = workspaceAppResourceLoader;
        this.migrationService = migrationService;
    }

    @Override
    public void run(ApplicationArguments args) {
        long started = System.nanoTime();
        int processed = 0;
        int applied = 0;
        for (var appModule : workspaceAppResourceLoader.installedAppModules()) {
            Path changelogDirectory = changelogDirectory(appModule.moduleDir());
            if (!Files.isDirectory(changelogDirectory)) {
                continue;
            }
            String app = appModule.manifest() != null
                    ? appModule.manifest().appId()
                    : appModule.moduleDir().getFileName().toString();
            // Optional app-owned compatibility prelude; historical files retain their order/checksums.
            Path postgresPrelude = changelogDirectory.getParent().resolve("postgresql-bootstrap.xml");
            if (Files.isRegularFile(postgresPrelude)) {
                processed++;
                if (migrationService.executeMigrationIfChanged(key(app, postgresPrelude), postgresPrelude.toString())) {
                    applied++;
                }
            }
            for (Path changelog : appModule.changelogFiles()) {
                processed++;
                if (migrationService.executeMigrationIfChanged(key(app, changelog), changelog.toString())) {
                    applied++;
                }
            }
        }
        if (processed > 0) {
            log.info("Installed app changelogs: {} of {} needed applying ({} ms)",
                    applied, processed, (System.nanoTime() - started) / 1_000_000);
        } else {
            log.info("No installed app changelog files were processed.");
        }
    }

    private static String key(String app, Path changelog) {
        return "app/" + app + "/" + changelog.getFileName();
    }

    private Path changelogDirectory(Path moduleDir) {
        Path source = moduleDir.resolve(CHANGELOG_DIRECTORY);
        return Files.isDirectory(source) ? source : moduleDir.resolve("db/changelog/updates");
    }
}
