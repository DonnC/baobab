package com.baobab.core.generator;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

class BaobabMigrationServiceTest {

    @TempDir Path directory;

    private final DriverManagerDataSource dataSource = new DriverManagerDataSource(
            "jdbc:h2:mem:migration_" + UUID.randomUUID().toString().replace("-", "") + ";DB_CLOSE_DELAY=-1", "sa", "");
    private final BaobabMigrationService migrations = new BaobabMigrationService(dataSource);

    @Test
    void anUnchangedChangelogIsNotRunAgain() throws Exception {
        Path changelog = changelog("widget.xml", "createTable", "id");

        assertThat(migrations.executeMigrationIfChanged("runtime/widget.xml", changelog.toString())).isTrue();
        assertThat(migrations.executeMigrationIfChanged("runtime/widget.xml", changelog.toString())).isFalse();

        Files.writeString(changelog, changelogXml("widget-2", "addColumn", "label"));
        assertThat(migrations.executeMigrationIfChanged("runtime/widget.xml", changelog.toString()))
                .as("changed content runs").isTrue();
        assertThat(new JdbcTemplate(dataSource).queryForList(
                "SELECT column_name FROM information_schema.columns WHERE table_name = 'WIDGET'", String.class))
                .contains("ID", "LABEL");
    }

    @Test
    void changelogsThatMustAlwaysRunAreNeverSkipped() throws Exception {
        Path always = directory.resolve("always.xml");
        Files.writeString(always, """
                <databaseChangeLog xmlns="http://www.liquibase.org/xml/ns/dbchangelog"
                    xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance"
                    xsi:schemaLocation="http://www.liquibase.org/xml/ns/dbchangelog http://www.liquibase.org/xml/ns/dbchangelog/dbchangelog-latest.xsd">
                  <changeSet id="refresh" author="test" runAlways="true">
                    <sql>SELECT 1</sql>
                  </changeSet>
                </databaseChangeLog>
                """);

        assertThat(migrations.executeMigrationIfChanged("app/demo/always.xml", always.toString())).isTrue();
        assertThat(migrations.executeMigrationIfChanged("app/demo/always.xml", always.toString())).isTrue();
    }

    @Test
    void skippingCanBeTurnedOff() throws Exception {
        BaobabMigrationService always = new BaobabMigrationService(dataSource, false);
        Path changelog = changelog("gadget.xml", "createTable", "id");

        assertThat(always.executeMigrationIfChanged("runtime/gadget.xml", changelog.toString())).isTrue();
        assertThat(always.executeMigrationIfChanged("runtime/gadget.xml", changelog.toString())).isTrue();
    }

    @Test
    void aChangelogThatHadNothingToDoIsReadAgainWhenItsContentChanges() throws Exception {
        BaobabMigrationService always = new BaobabMigrationService(dataSource, false);
        Path changelog = changelog("part.xml", "createTable", "id");
        for (int run = 0; run < 3; run++) {
            always.executeMigration(changelog.toString());
        }

        Files.writeString(changelog, changelogXml("part-2", "addColumn", "label"));
        always.executeMigration(changelog.toString());

        assertThat(new JdbcTemplate(dataSource).queryForList(
                "SELECT column_name FROM information_schema.columns WHERE table_name = 'PART'", String.class))
                .contains("LABEL");
    }

    @Test
    @Timeout(60)
    void migrationsRunningTogetherAllFinishAndLeaveNoLockBehind() throws Exception {
        record Target(DriverManagerDataSource database, BaobabMigrationService service) { }
        List<Target> targets = new ArrayList<>();
        for (int index = 0; index < 4; index++) {
            DriverManagerDataSource database = new DriverManagerDataSource(
                    "jdbc:h2:mem:together_" + UUID.randomUUID().toString().replace("-", "") + ";DB_CLOSE_DELAY=-1", "sa", "");
            targets.add(new Target(database, new BaobabMigrationService(database, false)));
        }
        List<Path> changelogs = new ArrayList<>();
        for (String name : List.of("bolt", "nut", "screw", "nail", "hinge", "latch")) {
            changelogs.add(changelog(name + ".xml", "createTable", "id"));
        }

        ExecutorService threads = Executors.newFixedThreadPool(targets.size());
        try {
            List<Future<?>> runs = new ArrayList<>();
            for (Target target : targets) {
                runs.add(threads.submit(() -> changelogs.forEach(file -> target.service().executeMigration(file.toString()))));
            }
            for (Future<?> run : runs) {
                run.get(45, TimeUnit.SECONDS);
            }
        } finally {
            threads.shutdownNow();
        }

        for (Target target : targets) {
            assertThat(new JdbcTemplate(target.database()).queryForObject(
                    "SELECT COUNT(*) FROM databasechangeloglock WHERE locked = TRUE", Integer.class)).isZero();
        }
    }

    private Path changelog(String name, String change, String column) throws Exception {
        Path file = directory.resolve(name);
        Files.writeString(file, changelogXml(name.replace(".xml", ""), change, column));
        return file;
    }

    private static String changelogXml(String id, String change, String column) {
        String table = id.replaceAll("[^a-z].*", "");
        String body = change.equals("createTable")
                ? "<createTable tableName=\"" + table + "\"><column name=\"" + column + "\" type=\"int\"/></createTable>"
                : "<addColumn tableName=\"" + table + "\"><column name=\"" + column + "\" type=\"varchar(40)\"/></addColumn>";
        return """
                <databaseChangeLog xmlns="http://www.liquibase.org/xml/ns/dbchangelog"
                    xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance"
                    xsi:schemaLocation="http://www.liquibase.org/xml/ns/dbchangelog http://www.liquibase.org/xml/ns/dbchangelog/dbchangelog-latest.xsd">
                  <changeSet id="%s" author="test">%s</changeSet>
                </databaseChangeLog>
                """.formatted(id, body);
    }
}
