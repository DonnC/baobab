package com.baobab.server.bot;

import com.baobab.core.generator.BaobabMigrationService;
import javax.sql.DataSource;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

/**
 * Drops the tables of the automation engine that bots replaced, on sites that had them. A site that never had them
 * marks each change as run. Runs once: the same ledger app changelogs use skips an unchanged changelog.
 */
@Component
@Order(0)
class RetiredAutomationTables implements ApplicationRunner {
    static final String CHANGELOG = "com/baobab/server/bot/retired-automation-changelog.yaml";
    static final String LEDGER_KEY = "framework:retired-automation";

    private final DataSource dataSource;

    RetiredAutomationTables(DataSource dataSource) {
        this.dataSource = dataSource;
    }

    @Override
    public void run(ApplicationArguments args) {
        new BaobabMigrationService(dataSource).executeClasspathMigrationIfChanged(LEDGER_KEY, CHANGELOG, RetiredAutomationTables.class.getClassLoader());
    }
}
