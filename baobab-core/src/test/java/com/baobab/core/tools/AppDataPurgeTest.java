package com.baobab.core.tools;

import java.util.ArrayList;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class AppDataPurgeTest {
    @TempDir Path files;

    @ParameterizedTest
    @ValueSource(strings = {"", ";MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE"})
    void removesOnlyTheUninstalledAppsDataAndMigrationHistory(String dialect) throws Exception {
        try (Connection db = DriverManager.getConnection("jdbc:h2:mem:" + UUID.randomUUID() + dialect, "sa", "")) {
            exec(db, "CREATE TABLE tabTask (id UUID PRIMARY KEY, name VARCHAR(140))",
                    "CREATE TABLE tabSubTaskItem (id UUID PRIMARY KEY, parent VARCHAR(140))",
                    "CREATE TABLE tabRetired (id UUID PRIMARY KEY)",
                    "CREATE TABLE tabInvoice (id UUID PRIMARY KEY, name VARCHAR(140))",
                    "CREATE TABLE tabComment (id UUID PRIMARY KEY, reference_type VARCHAR(140), reference_id VARCHAR(140))",
                    "CREATE TABLE tabFile (id UUID PRIMARY KEY, attached_to_type VARCHAR(140), attached_to_id VARCHAR(140), additional_data CLOB)",
                    "CREATE TABLE tabVersion (id UUID PRIMARY KEY, ref_type VARCHAR(140))",
                    "CREATE TABLE tabRolePermission (id UUID PRIMARY KEY, module VARCHAR(140), document_type VARCHAR(140))",
                    "CREATE TABLE tabWebPage (id UUID PRIMARY KEY, module VARCHAR(140))",
                    "CREATE TABLE tabInstalledApp (id UUID PRIMARY KEY, app_id VARCHAR(140))",
                    "CREATE TABLE tabBackgroundJob (id UUID PRIMARY KEY, job_class VARCHAR(400))",
                    "CREATE TABLE tabNamingSequence (resource_name VARCHAR(140), next_value BIGINT)",
                    "CREATE TABLE baobab_applied_changelog (changelog_key VARCHAR(400) PRIMARY KEY, content_sha256 VARCHAR(64))",
                    "CREATE TABLE databasechangelog (id VARCHAR(255), author VARCHAR(255), filename VARCHAR(255))");
            String comment = UUID.randomUUID().toString();
            exec(db, "INSERT INTO tabTask VALUES (RANDOM_UUID(), 'TASK-1')",
                    "INSERT INTO tabInvoice VALUES (RANDOM_UUID(), 'INV-1')",
                    "INSERT INTO tabComment VALUES ('" + comment + "', 'Task', 'TASK-1')",
                    "INSERT INTO tabComment VALUES (RANDOM_UUID(), 'Invoice', 'INV-1')",
                    "INSERT INTO tabFile VALUES (RANDOM_UUID(), 'Task', 'TASK-1', '{\"storage_path\":\"task/report.pdf\"}')",
                    "INSERT INTO tabFile VALUES (RANDOM_UUID(), 'Comment', '" + comment + "', '{\"storage_path\":\"comments/note.png\"}')",
                    "INSERT INTO tabFile VALUES (RANDOM_UUID(), 'Invoice', 'INV-1', '{\"storage_path\":\"invoice/keep.pdf\"}')",
                    "INSERT INTO tabFile VALUES (RANDOM_UUID(), 'Task', 'TASK-2', '{\"storage_path\":\"../outside.txt\"}')",
                    "INSERT INTO tabVersion VALUES (RANDOM_UUID(), 'Task')", "INSERT INTO tabVersion VALUES (RANDOM_UUID(), 'Invoice')",
                    "INSERT INTO tabRolePermission VALUES (RANDOM_UUID(), 'task', NULL)",
                    "INSERT INTO tabRolePermission VALUES (RANDOM_UUID(), 'task', 'Task')",
                    "INSERT INTO tabRolePermission VALUES (RANDOM_UUID(), 'finance', 'Invoice')",
                    "INSERT INTO tabWebPage VALUES (RANDOM_UUID(), 'task')", "INSERT INTO tabWebPage VALUES (RANDOM_UUID(), 'finance')",
                    "INSERT INTO tabInstalledApp VALUES (RANDOM_UUID(), 'task')", "INSERT INTO tabInstalledApp VALUES (RANDOM_UUID(), 'finance')",
                    "INSERT INTO tabBackgroundJob VALUES (RANDOM_UUID(), 'com.example.testapp.jobs.Reminder')",
                    "INSERT INTO tabBackgroundJob VALUES (RANDOM_UUID(), 'com.example.testappforce.Other')",
                    "INSERT INTO tabNamingSequence VALUES ('Task', 4)", "INSERT INTO tabNamingSequence VALUES ('Invoice', 9)",
                    "INSERT INTO baobab_applied_changelog VALUES ('app/task/001.xml', 'a')",
                    "INSERT INTO baobab_applied_changelog VALUES ('runtime/runtime_prepare_task.xml', 'b')",
                    "INSERT INTO baobab_applied_changelog VALUES ('app/finance/001.xml', 'c')",
                    "INSERT INTO databasechangelog VALUES ('task-1', 'dev', '001.xml')",
                    "INSERT INTO databasechangelog VALUES ('finance-1', 'dev', '001.xml')",
                    "INSERT INTO databasechangelog VALUES ('t-prep', 'baobab', 'runtime_prepare_task.xml')",
                    "INSERT INTO databasechangelog VALUES ('i-prep', 'baobab', 'runtime_prepare_invoice.xml')");
            for (String stored : List.of("task/report.pdf", "comments/note.png", "invoice/keep.pdf")) {
                Files.createDirectories(files.resolve(stored).getParent());
                Files.writeString(files.resolve(stored), stored);
            }
            Path outside = files.getParent().resolve("outside.txt");
            Files.writeString(outside, "must survive");

            var plan = new AppDataPurge.Plan("task", "com.example.testapp", List.of("Task", "SubTaskItem"),
                    List.of("tabTask", "tabSubTaskItem", "tabRetired"), List.of(new AppDataPurge.Changelog("001.xml", List.of("task-1"))), files);
            var report = AppDataPurge.purge(db, plan);

            assertThat(tables(db)).doesNotContain("tabtask", "tabsubtaskitem", "tabretired").contains("tabinvoice");
            assertThat(count(db, "tabComment")).isEqualTo(1);
            assertThat(count(db, "tabFile")).as("only the other app's file remains").isEqualTo(1);
            assertThat(count(db, "tabVersion")).isEqualTo(1);
            assertThat(count(db, "tabRolePermission")).isEqualTo(1);
            assertThat(count(db, "tabWebPage")).isEqualTo(1);
            assertThat(count(db, "tabInstalledApp")).isEqualTo(1);
            assertThat(count(db, "tabBackgroundJob")).as("a package with the same prefix is not this app").isEqualTo(1);
            assertThat(count(db, "tabNamingSequence")).isEqualTo(1);
            assertThat(count(db, "baobab_applied_changelog")).isEqualTo(1);
            assertThat(strings(db, "SELECT id FROM databasechangelog ORDER BY id")).containsExactly("finance-1", "i-prep");
            assertThat(Files.exists(files.resolve("task/report.pdf"))).isFalse();
            assertThat(Files.exists(files.resolve("comments/note.png"))).isFalse();
            assertThat(Files.exists(files.resolve("invoice/keep.pdf"))).isTrue();
            assertThat(Files.exists(outside)).as("a stored path is never followed outside the files folder").isTrue();
            assertThat(report.path("filesRemoved").asInt()).isEqualTo(2);
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"", ";MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE"})
    void removesTheFieldsTheAppAddedToOtherDocumentsButNotAnotherAppsWithALongerPrefix(String dialect) throws Exception {
        try (Connection db = DriverManager.getConnection("jdbc:h2:mem:" + UUID.randomUUID() + dialect, "sa", "")) {
            exec(db, "CREATE TABLE tabUser (id UUID PRIMARY KEY, email VARCHAR(140), custom_hr_branch VARCHAR(140),"
                            + " __del_20261201_custom_hr_grade VARCHAR(140), custom_hr_extra_badge VARCHAR(140), additional_data CLOB)",
                    "INSERT INTO tabUser VALUES (RANDOM_UUID(), 'a@example.org', 'North', 'B2', 'X-1',"
                            + " '{\"custom_hr_notes\":\"Night shift\",\"custom_hr_extra_note\":\"keep\",\"bio\":\"keep\"}')");

            var plan = new AppDataPurge.Plan("hr", "", List.of(), List.of(), List.of(), files, List.of("hr-extra"));
            var report = AppDataPurge.purge(db, plan);

            assertThat(strings(db, "SELECT LOWER(COLUMN_NAME) FROM INFORMATION_SCHEMA.COLUMNS WHERE LOWER(TABLE_NAME) = 'tabuser'"))
                    .contains("email", "custom_hr_extra_badge", "additional_data")
                    .doesNotContain("custom_hr_branch", "__del_20261201_custom_hr_grade");
            assertThat(strings(db, "SELECT additional_data FROM tabUser").get(0))
                    .doesNotContain("custom_hr_notes").contains("custom_hr_extra_note", "bio");
            assertThat(report.path("customColumnsDropped")).hasSize(2);
            assertThat(report.path("customValuesRemoved").asInt()).isEqualTo(1);
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"", ";MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE"})
    void removesTheAppsBotsWithTheirRunsStepsAndRunFiles(String dialect) throws Exception {
        try (Connection db = DriverManager.getConnection("jdbc:h2:mem:" + UUID.randomUUID() + dialect, "sa", "")) {
            exec(db, "CREATE TABLE tabFile (id UUID PRIMARY KEY, attached_to_type VARCHAR(140), attached_to_id VARCHAR(140), additional_data CLOB)",
                    "CREATE TABLE tabBot (id UUID PRIMARY KEY, bot_name VARCHAR(80), app VARCHAR(140))",
                    "CREATE TABLE tabBotRun (id UUID PRIMARY KEY, bot UUID REFERENCES tabBot(id), reference_type VARCHAR(140),"
                            + " parent_run UUID REFERENCES tabBotRun(id))",
                    "CREATE TABLE tabBotRunStep (id UUID PRIMARY KEY, run UUID REFERENCES tabBotRun(id))");
            String mine = UUID.randomUUID().toString(), other = UUID.randomUUID().toString();
            String myRun = UUID.randomUUID().toString(), otherRun = UUID.randomUUID().toString();
            exec(db, "INSERT INTO tabBot VALUES ('" + mine + "', 'register-supplier', 'bots-demo')",
                    "INSERT INTO tabBot VALUES ('" + other + "', 'invoice-bot', 'billing')",
                    "INSERT INTO tabBotRun VALUES ('" + myRun + "', '" + mine + "', NULL, NULL)",
                    "INSERT INTO tabBotRun VALUES (RANDOM_UUID(), '" + mine + "', NULL, '" + myRun + "')",
                    "INSERT INTO tabBotRun VALUES ('" + otherRun + "', '" + other + "', 'Invoice', '" + myRun + "')",
                    "INSERT INTO tabBotRun VALUES (RANDOM_UUID(), '" + other + "', 'SupplierRequest', NULL)",
                    "INSERT INTO tabBotRunStep VALUES (RANDOM_UUID(), '" + myRun + "')",
                    "INSERT INTO tabBotRunStep VALUES (RANDOM_UUID(), '" + otherRun + "')",
                    "INSERT INTO tabFile VALUES (RANDOM_UUID(), 'BotRun', '" + myRun + "', '{\"storage_path\":\"bots/shot.png\"}')",
                    "INSERT INTO tabFile VALUES (RANDOM_UUID(), 'BotRun', '" + otherRun + "', '{\"storage_path\":\"bots/keep.png\"}')");
            for (String stored : List.of("bots/shot.png", "bots/keep.png")) {
                Files.createDirectories(files.resolve(stored).getParent());
                Files.writeString(files.resolve(stored), stored);
            }

            AppDataPurge.purge(db, new AppDataPurge.Plan("bots-demo", "com.example.botsdemo", List.of("SupplierRequest"), List.of(),
                    List.of(), files));

            assertThat(strings(db, "SELECT bot_name FROM tabBot")).containsExactly("invoice-bot");
            assertThat(count(db, "tabBotRun")).as("another app's run about its own record stays; one about this app's record goes")
                    .isEqualTo(1);
            assertThat(count(db, "tabBotRunStep")).isEqualTo(1);
            assertThat(strings(db, "SELECT CAST(parent_run AS VARCHAR) FROM tabBotRun")).as("the kept child run loses its removed parent")
                    .containsExactly((String) null);
            assertThat(count(db, "tabFile")).isEqualTo(1);
            assertThat(Files.exists(files.resolve("bots/shot.png"))).isFalse();
            assertThat(Files.exists(files.resolve("bots/keep.png"))).isTrue();
        }
    }

    private static void exec(Connection db, String... statements) throws Exception {
        try (var statement = db.createStatement()) {
            for (String sql : statements) statement.execute(sql);
        }
    }

    private static int count(Connection db, String table) throws Exception {
        try (var statement = db.createStatement(); var rs = statement.executeQuery("SELECT COUNT(*) FROM " + table)) {
            rs.next();
            return rs.getInt(1);
        }
    }

    private static List<String> tables(Connection db) throws Exception {
        return strings(db, "SELECT LOWER(TABLE_NAME) FROM INFORMATION_SCHEMA.TABLES WHERE TABLE_TYPE='BASE TABLE'");
    }

    private static List<String> strings(Connection db, String sql) throws Exception {
        var values = new ArrayList<String>();
        try (var statement = db.createStatement(); var rs = statement.executeQuery(sql)) {
            while (rs.next()) values.add(rs.getString(1));
        }
        return values;
    }
}
