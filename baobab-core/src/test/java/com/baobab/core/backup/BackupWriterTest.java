package com.baobab.core.backup;

import java.nio.charset.StandardCharsets;
import java.sql.DriverManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.Statement;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class BackupWriterTest {

    @TempDir
    Path root;

    private BackupDatabase database;
    private Path files;
    private FolderBackupDestination destination;

    @BeforeEach
    void site() throws Exception {
        database = new BackupDatabase("jdbc:h2:file:" + root.resolve("db/site") + ";MODE=PostgreSQL", "sa", "");
        try (Connection connection = DriverManager.getConnection(database.url(), "sa", ""); Statement statement = connection.createStatement()) {
            statement.execute("CREATE TABLE tabnote (id INT PRIMARY KEY, body VARCHAR(100))");
            statement.execute("INSERT INTO tabnote VALUES (1, 'kept')");
        }
        files = Files.createDirectories(root.resolve("files"));
        write("a/report.pdf", "first report", 1000);
        write("a.txt", "beside the folder", 1000);
        write("photos/" + "very-long-name-".repeat(12) + "é.jpg", "a photo with a long name", 1000);
        destination = new FolderBackupDestination(root.resolve("backups"));
    }

    @Test
    void aBackupHoldsTheDatabaseKeysAndEveryFileAndRestoresThem() throws Exception {
        BackupManifest made = writer().write();

        assertThat(made.filesFull()).isTrue();
        assertThat(made.filesTotal()).isEqualTo(3);
        assertThat(made.needs()).isEmpty();
        assertThat(BackupArchive.names(root.resolve("backups/" + made.archive()))).startsWith(BackupManifest.ENTRY, BackupIndex.ENTRY, "keys/k1.key")
                .contains("database/" + H2Backup.FILE, "files/a.txt", "files/a/report.pdf");
        assertThat(root.resolve("backups/" + made.name() + BackupManifest.SIDECAR)).exists();

        BackupArchive.Extracted out = BackupArchive.extract(root.resolve("backups/" + made.archive()), root.resolve("work"), root.resolve("restored"), null);
        assertThat(out.keys()).containsEntry("k1", "a2V5LW9uZQ==");
        assertThat(Files.readString(root.resolve("restored/a/report.pdf"))).isEqualTo("first report");
        assertThat(Files.readString(root.resolve("restored/photos/" + "very-long-name-".repeat(12) + "é.jpg"))).isEqualTo("a photo with a long name");
        assertThat(Files.getLastModifiedTime(root.resolve("restored/a.txt")).toMillis()).isEqualTo(1_000_000L);
        assertThat(out.database().resolve(H2Backup.FILE)).exists();
    }

    @Test
    void laterBackupsHoldOnlyChangedFilesAndARestoreTakesTheRestFromTheEarlierOnes() throws Exception {
        BackupManifest first = writer().write();
        write("a/report.pdf", "second report, longer", 2000);
        write("b/new.pdf", "added", 2000);
        Files.delete(files.resolve("a.txt"));
        BackupManifest second = writer().write();
        write("b/new.pdf", "added, then changed", 3000);
        BackupManifest third = writer().write();

        assertThat(second.filesFull()).isFalse();
        assertThat(second.filesInArchive()).isEqualTo(2);
        assertThat(second.filesTotal()).isEqualTo(3);
        assertThat(second.needs()).containsExactly(first.name());
        assertThat(third.filesInArchive()).isEqualTo(1);
        assertThat(third.needs()).containsExactly(first.name(), second.name());

        BackupArchive.extract(root.resolve("backups/" + third.archive()), root.resolve("work"), root.resolve("restored"), null);
        assertThat(Files.readString(root.resolve("restored/a/report.pdf"))).isEqualTo("second report, longer");
        assertThat(Files.readString(root.resolve("restored/b/new.pdf"))).isEqualTo("added, then changed");
        assertThat(root.resolve("restored/a.txt")).doesNotExist();
        assertThat(root.resolve("restored/photos")).isNotEmptyDirectory();

        Files.delete(root.resolve("backups/" + first.archive()));
        assertThatThrownBy(() -> BackupArchive.extract(root.resolve("backups/" + third.archive()), root.resolve("work2"), root.resolve("restored2"), null))
                .hasMessageContaining(first.archive() + " is missing");
    }

    @Test
    void everyFileIsInABackupAgainOnceTheWeekIsOver() throws Exception {
        BackupManifest first = writer().write();
        BackupManifest next = writer().fullEveryDays(1).write();
        assertThat(next.filesFull()).isFalse();
        // Make the first look a week old.
        Path sidecar = root.resolve("backups/" + first.name() + BackupManifest.SIDECAR);
        Files.writeString(sidecar, Files.readString(sidecar).replaceFirst("\"created_at\" : \"[^\"]+\"", "\"created_at\" : \"" + Instant.now().minus(Duration.ofDays(8)) + "\""));
        assertThat(writer().write().filesFull()).isTrue();
    }

    @Test
    void anEncryptedBackupHidesEverythingButTheManifestAndNeedsItsPassphrase() throws Exception {
        char[] passphrase = "a long backup passphrase".toCharArray();
        BackupManifest made = writer().passphrase(passphrase).write();
        Path archive = root.resolve("backups/" + made.archive());

        assertThat(BackupArchive.names(archive)).allMatch(name -> name.equals(BackupManifest.ENTRY) || name.endsWith(BackupArchive.SEALED));
        String plain = new String(BackupArchive.stream(archive).readAllBytes(), StandardCharsets.ISO_8859_1);
        assertThat(plain).doesNotContain("first report", "report.pdf", "a2V5LW9uZQ==", "tabnote");

        assertThatThrownBy(() -> BackupArchive.extract(archive, root.resolve("work"), root.resolve("restored"), null)).hasMessageContaining("encrypted");
        assertThatThrownBy(() -> BackupArchive.extract(archive, root.resolve("work"), root.resolve("restored"), new BackupCipher.Opener("not the passphrase".toCharArray())))
                .hasMessageContaining("passphrase is not right");
        write("a/report.pdf", "changed", 5000);
        BackupManifest next = writer().passphrase(passphrase).write();
        assertThat(next.filesInArchive()).isEqualTo(1);
        BackupArchive.extract(root.resolve("backups/" + next.archive()), root.resolve("work3"), root.resolve("restored3"), new BackupCipher.Opener(passphrase));
        assertThat(Files.readString(root.resolve("restored3/a/report.pdf"))).isEqualTo("changed");
        assertThat(Files.readString(root.resolve("restored3/a.txt"))).isEqualTo("beside the folder");
    }

    @Test
    void theDatabaseDumpLoadsBack() throws Exception {
        BackupManifest made = writer().write();
        BackupArchive.Extracted out = BackupArchive.extract(root.resolve("backups/" + made.archive()), root.resolve("work"), root.resolve("restored"), null);
        BackupDatabase restored = new BackupDatabase("jdbc:h2:file:" + root.resolve("other/site") + ";MODE=PostgreSQL", "sa", "");
        H2Backup.stage(restored, out.database().resolve(H2Backup.FILE), Files.createDirectories(root.resolve("stage"))).run();
        try (Connection connection = restored.connect(); Statement statement = connection.createStatement(); ResultSet row = statement.executeQuery("SELECT body FROM tabnote")) {
            row.next();
            assertThat(row.getString(1)).isEqualTo("kept");
        }
    }

    @Test
    void thousandsOfFilesAreComparedWithoutCopyingTheUnchanged() throws Exception {
        for (int i = 0; i < 3000; i++) write("bulk/" + (i % 50) + "/file-" + i + ".txt", "file " + i, 1000);
        BackupManifest first = writer().write();
        write("bulk/7/file-7.txt", "changed", 9000);
        BackupManifest second = writer().write();
        assertThat(first.filesTotal()).isEqualTo(3003);
        assertThat(second.filesInArchive()).isEqualTo(1);
        assertThat(second.archiveBytes()).isLessThan(first.archiveBytes());
    }

    @Test
    void retentionKeepsTheNewestAndWhatTheyNeed() {
        Instant now = Instant.parse("2026-12-30T12:00:00Z");
        BackupManifest fullOld = backup("full-old", now.minus(Duration.ofDays(40)), true, List.of());
        BackupManifest incOld = backup("inc-old", now.minus(Duration.ofDays(39)), false, List.of("full-old"));
        BackupManifest full = backup("full", now.minus(Duration.ofDays(33)), true, List.of());
        BackupManifest inc = backup("inc", now.minus(Duration.ofDays(29)), false, List.of("full"));

        assertThat(BackupCatalog.expired(List.of(fullOld, incOld, full, inc), 30, 1, now)).extracting(BackupManifest::name)
                .containsExactly("full-old", "inc-old");
        // The third newest is kept, and so is the full backup it needs.
        assertThat(BackupCatalog.expired(List.of(fullOld, incOld, full, inc), 30, 3, now)).isEmpty();
        assertThat(BackupCatalog.toFree(List.of(fullOld, incOld, full, inc), 150, 2)).extracting(BackupManifest::name)
                .containsExactly("full-old", "inc-old");
    }

    private BackupManifest backup(String name, Instant at, boolean full, List<String> needs) {
        return new BackupManifest(name, at, "h2", 0, 1, true, full, 1, 1, 1, needs, false, null, List.of(), "schedule", 100);
    }

    private BackupWriter writer() {
        return BackupWriter.to(destination).h2(database, database::connect).files(files).keys(Map.of("k1", "a2V5LW9uZQ=="), "k1")
                .staging(root.resolve("staging"));
    }

    private void write(String path, String text, long seconds) throws Exception {
        Path file = files.resolve(path);
        Files.createDirectories(file.getParent());
        Files.writeString(file, text);
        Files.setLastModifiedTime(file, FileTime.fromMillis(seconds * 1000));
    }
}
