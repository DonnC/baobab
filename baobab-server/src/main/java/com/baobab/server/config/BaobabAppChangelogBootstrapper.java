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
        int processed = 0;
        workspaceAppResourceLoader.installedAppModules().forEach(appModule -> {
            Path changelogDirectory = changelogDirectory(appModule.moduleDir());
            if (!Files.isDirectory(changelogDirectory)) {
                return;
            }
            // Optional app-owned compatibility prelude; historical files retain their order/checksums.
            Path postgresPrelude = changelogDirectory.getParent().resolve("postgresql-bootstrap.xml");
            if (Files.isRegularFile(postgresPrelude)) {
                migrationService.executeMigration(postgresPrelude.toString());
            }
            appModule.changelogFiles().forEach(changelog -> {
                migrationService.executeMigration(changelog.toString());
            });
        });
        for (var appModule : workspaceAppResourceLoader.installedAppModules()) {
            Path changelogDirectory = changelogDirectory(appModule.moduleDir());
            if (!Files.isDirectory(changelogDirectory)) {
                continue;
            }
            processed += appModule.changelogFiles().size();
        }
        if (processed > 0) {
            log.info("Processed {} installed app changelog file(s)", processed);
        } else {
            log.info("No installed app changelog files were processed.");
        }
    }

    private Path changelogDirectory(Path moduleDir) {
        Path source = moduleDir.resolve(CHANGELOG_DIRECTORY);
        return Files.isDirectory(source) ? source : moduleDir.resolve("db/changelog/updates");
    }
}
