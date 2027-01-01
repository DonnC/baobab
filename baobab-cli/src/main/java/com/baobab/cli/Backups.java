package com.baobab.cli;

import com.baobab.cli.support.Terminal;
import com.baobab.core.backup.BackupArchive;
import com.baobab.core.backup.BackupCipher;
import com.baobab.core.backup.BackupDatabase;
import com.baobab.core.backup.BackupLog;
import com.baobab.core.backup.BackupManifest;
import com.baobab.core.backup.BackupWriter;
import com.baobab.core.backup.FolderBackupDestination;
import com.baobab.core.backup.H2Backup;
import com.baobab.core.backup.PostgresBackup;
import com.baobab.core.backup.PostgresTools;
import com.baobab.core.exception.BaobabConfigurationException;
import com.baobab.core.exception.BaobabValidationException;
import java.nio.file.attribute.PosixFilePermissions;
import picocli.CommandLine.Command;
import picocli.CommandLine.Option;
import picocli.CommandLine.Parameters;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;

/**
 * {@code baobab backup} and {@code baobab restore}, over the same backups the server makes on its schedule: one
 * {@code baobab-<time>.tar.zst} per backup (see {@link BackupWriter}). A restore changes the database, the files and
 * the keys together or not at all: everything slow or likely to fail is prepared first, and the database is switched
 * last, in one step.
 */
final class Backups {

    private Backups() {
    }

    static final BackupLog TERMINAL = new BackupLog() {
        @Override public void say(String message) { Terminal.say(message); }
        @Override public void warn(String message) { Terminal.warn(message); }
    };

    @Command(name = "backup", description = "Save the database, uploaded files and site keys as one .tar.zst file. Unchanged files are taken from the week's earlier backups in the same folder.")
    static final class Backup implements Callable<Integer> {
        @Option(names = {"-o", "--output"}, description = "The folder to write it in (default: .baobab/backups, where the server's backups go).")
        Path output;

        @Option(names = "--no-files", description = "Leave the uploaded files out.")
        boolean noFiles;

        @Option(names = "--full", description = "Put every uploaded file in this backup, not only the changed ones.")
        boolean full;

        @Option(names = "--encrypt", description = "Encrypt it with a passphrase (from BAOBAB_BACKUP_PASSPHRASE, or asked for). Backups are always encrypted when that variable is set.")
        boolean encrypt;

        @Override
        public Integer call() {
            Workspace workspace = Workspace.current();
            char[] passphrase = encrypt ? passphrase(true) : BackupCipher.fromEnvironment();
            Path archive = workspace.exclusively(() -> create(workspace, Database.of(workspace), output, !noFiles, passphrase, full));
            Terminal.ok("Backed up to " + archive);
            return 0;
        }
    }

    @Command(name = "restore", description = "Put back a backup (.tar.zst), replacing the current data. Baobab must be stopped.")
    static final class Restore implements Callable<Integer> {
        @Parameters(paramLabel = "FILE", description = "The backup file; the earlier backups it needs must be in the same folder.")
        Path file;

        @Option(names = {"-y", "--yes"}, description = "Do not ask for confirmation.")
        boolean yes;

        @Override
        public Integer call() {
            Workspace workspace = Workspace.current();
            return workspace.exclusively(() -> {
                requireStopped(workspace, "restoring");
                Path backup = file.toAbsolutePath().normalize();
                BackupManifest manifest = manifestOf(backup);
                if (!yes && !Terminal.confirm("Replace this workspace's data with the backup made " + manifest.createdAt() + "?", false, "--yes")) {
                    Terminal.say("Nothing was changed.");
                    return 1;
                }
                restore(workspace, backup);
                Terminal.ok("Restored " + backup.getFileName() + ".");
                return 0;
            });
        }
    }

    static Path create(Workspace workspace, Path output, boolean withFiles) {
        return create(workspace, Database.of(workspace), output, withFiles);
    }

    /** Automatic backups (before upgrades, uninstalls and pins) are encrypted when BAOBAB_BACKUP_PASSPHRASE is set. */
    static Path create(Workspace workspace, Database database, Path output, boolean withFiles) {
        return create(workspace, database, output, withFiles, BackupCipher.fromEnvironment(), false);
    }

    static Path create(Workspace workspace, Database database, Path output, boolean withFiles, char[] passphrase) {
        return create(workspace, database, output, withFiles, passphrase, false);
    }

    static Path create(Workspace workspace, Database database, Path output, boolean withFiles, char[] passphrase, boolean allFiles) {
        if (!database.isH2() && !database.isPostgres()) throw new BaobabConfigurationException("Only H2 files and PostgreSQL can be backed up.");
        if (database.isH2()) requireStopped(workspace, "backing up the local database");
        Path folder = output != null ? output.toAbsolutePath().normalize() : workspace.dataDir().resolve("backups");
        SiteKeys keys = new SiteKeys(workspace);
        BackupDatabase target = database.forBackup();
        BackupWriter writer = BackupWriter.to(new FolderBackupDestination(folder)).keys(keys.keyring(), keys.currentId()).passphrase(passphrase)
                .allFiles(allFiles).staging(workspace.dataDir().resolve("staging")).log(TERMINAL).trigger("command line");
        if (database.isH2()) writer.h2(target, target::connect);
        else writer.postgres(target);
        if (withFiles) writer.files(workspace.dataDir().resolve("files"));
        return folder.resolve(writer.write().archive());
    }

    static void restore(Workspace workspace, Path backup) {
        restore(workspace, Database.of(workspace), backup);
    }

    static void restore(Workspace workspace, Database database, Path backup) {
        restore(workspace, database, backup, null);
    }

    /** {@code passphrase} opens an encrypted backup; null asks for it (or reads BAOBAB_BACKUP_PASSPHRASE) when needed. */
    static void restore(Workspace workspace, Database database, Path backup, char[] passphrase) {
        BackupManifest manifest = manifestOf(backup);
        if (database.isPostgres() != "postgresql".equals(manifest.database())) {
            throw new BaobabValidationException(backup.getFileName() + " holds a" + ("h2".equals(manifest.database()) ? "n H2" : " PostgreSQL") + " database, but this site uses "
                    + (database.isPostgres() ? "PostgreSQL" : "H2") + ". Move the data with an export and import instead.");
        }
        BackupCipher.Opener opener = manifest.encrypted() ? new BackupCipher.Opener(passphrase != null ? passphrase : passphrase(false)) : null;
        SiteKeys keys = new SiteKeys(workspace);
        Path work = workspace.dataDir().resolve("staging/restore-" + UUID.randomUUID().toString().substring(0, 8));
        Path files = workspace.dataDir().resolve("files");
        Path restoredFiles = workspace.dataDir().resolve("restoring-files-" + work.getFileName());
        List<Runnable> undo = new ArrayList<>();
        boolean keep = false;
        try {
            Files.createDirectories(work);
            ownerOnly(work.getParent());
            ownerOnly(work);
            // Everything slow or likely to fail first. The database goes last: it changes in one step, or not at all.
            Terminal.say("Reading " + backup.getFileName() + (manifest.needs().isEmpty() ? "" : " and the " + manifest.needs().size() + " earlier backup(s) it needs") + ".");
            BackupArchive.Extracted extracted = BackupArchive.extract(backup, work, restoredFiles, opener);
            keys.check(extracted.keys(), manifest.secretKeyId());
            BackupDatabase target = database.forBackup();
            Runnable switchDatabase = database.isPostgres()
                    ? PostgresBackup.stage(PostgresTools.of(target), target, extracted.database().resolve(PostgresBackup.FOLDER), work, undo, TERMINAL)
                    : H2Backup.stage(target, extracted.database().resolve(H2Backup.FILE), work);
            if (manifest.filesIncluded()) {
                Files.createDirectories(restoredFiles);
                Path replaced = work.resolve("replaced-files");
                if (Files.exists(files)) {
                    Files.move(files, replaced);
                    undo.add(() -> move(replaced, files));
                }
                Files.createDirectories(files.getParent());
                move(restoredFiles, files);
                undo.add(() -> AppSources.delete(files));
            }
            undo.add(keys.remember());
            keys.install(extracted.keys(), manifest.secretKeyId());
            switchDatabase.run();
        } catch (RuntimeException | IOException failure) {
            try {
                for (Runnable step : undo.reversed()) step.run();
            } catch (RuntimeException problem) {
                keep = true;
                throw new BaobabConfigurationException("The restore failed (" + failure.getMessage() + "), and putting the files or keys back failed too ("
                        + problem.getMessage() + "). The database was not changed. The replaced files are in " + work.resolve("replaced-files"), failure);
            }
            if (failure instanceof RuntimeException runtime) throw runtime;
            throw new UncheckedIOException((IOException) failure);
        } finally {
            if (!keep) AppSources.delete(work);
            if (Files.exists(restoredFiles)) AppSources.delete(restoredFiles);
        }
    }

    /** The backup's manifest; refuses anything else, including the zip backups of earlier versions. */
    static BackupManifest manifestOf(Path backup) {
        if (!Files.isRegularFile(backup)) throw new BaobabValidationException("There is no backup file " + backup + ".");
        String name = backup.getFileName().toString();
        if (!name.endsWith(BackupManifest.ARCHIVE)) {
            throw new BaobabValidationException(name + " is not a Baobab backup (.tar.zst)." + (name.endsWith(".zip") || name.endsWith(".zip.enc")
                    ? " Zip backups were made by an earlier Baobab: restore it with that version, then back up again." : ""));
        }
        return BackupArchive.manifest(backup);
    }

    /** The environment's passphrase, else asks for one (twice when making a backup). */
    static char[] passphrase(boolean confirm) {
        char[] set = BackupCipher.fromEnvironment();
        if (set != null) return set;
        if (System.console() == null) {
            throw new BaobabValidationException("Set " + BackupCipher.ENVIRONMENT_VARIABLE + " to the backup passphrase; there is no terminal to ask for it.");
        }
        char[] first = System.console().readPassword("Backup passphrase: ");
        if (first == null) throw new BaobabValidationException("No passphrase was given.");
        if (confirm) {
            BackupCipher.checked(first);
            char[] again = System.console().readPassword("Again: ");
            if (again == null || !Arrays.equals(first, again)) throw new BaobabValidationException("The two passphrases differ.");
            Terminal.say("Keep this passphrase somewhere other than the server: without it the backup cannot be restored.");
        }
        return first;
    }

    private static void requireStopped(Workspace workspace, String what) {
        if (LocalServer.serving(workspace)) {
            throw new BaobabValidationException("Stop Baobab before " + what + ", so nothing writes meanwhile: baobab down");
        }
    }

    private static void move(Path from, Path to) {
        try {
            Files.move(from, to, StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException error) {
            throw new UncheckedIOException(error);
        }
    }

    /** Staging folders hold the whole database and the site keys while a restore runs: readable by this account only. */
    private static void ownerOnly(Path path) {
        try {
            if (path.getFileSystem().supportedFileAttributeViews().contains("posix")) {
                Files.setPosixFilePermissions(path, PosixFilePermissions.fromString("rwx------"));
            }
        } catch (IOException | UnsupportedOperationException ignored) {
            // The folder's own access applies where permissions cannot be set.
        }
    }
}
