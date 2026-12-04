package com.baobab.core.automation;

import com.baobab.core.generator.BaobabMigrationService;

import javax.sql.DataSource;

/**
 * Brings the automation tables up to date with the changelog shipped in this module. Liquibase records each
 * applied changeset, so a later release adds changesets and installations apply only those. An unchanged
 * changelog is skipped on boot through the same ledger app changelogs use.
 */
final class AutomationSchema {
    static final String CHANGELOG = "com/baobab/core/automation/automation-changelog.yaml";
    static final String LEDGER_KEY = "framework:automation";

    private AutomationSchema() {}

    static void apply(DataSource dataSource) {
        new BaobabMigrationService(dataSource).executeClasspathMigrationIfChanged(LEDGER_KEY, CHANGELOG, AutomationSchema.class.getClassLoader());
    }
}
