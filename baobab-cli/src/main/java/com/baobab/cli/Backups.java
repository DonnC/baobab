package com.baobab.cli;

import com.baobab.cli.support.Shell;
import com.baobab.cli.support.Terminal;
import com.baobab.core.exception.BaobabConfigurationException;
import com.baobab.core.exception.BaobabValidationException;
import com.baobab.core.utils.BaobabJsonUtils;
import picocli.CommandLine.Command;
import picocli.CommandLine.Option;
import picocli.CommandLine.Parameters;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.stream.Stream;

/**
 * A backup is a folder: the database dump, the uploaded files and the site keys, with a manifest. It is written to a
 * {@code .partial} folder and renamed when complete, so a backup that stopped halfway never looks finished. PostgreSQL
 * is dumped in parallel and compressed, and files unchanged since the previous backup are linked rather than copied
 * (see {@link PostgresBackup} and {@link BackupFiles}), so large databases and file stores stay practical to back up.
 * A restore changes the database, the files and the keys together or not at all: everything slow or likely to fail is
 * prepared first, and the database is switched last, in one step.
 */
final class Backups {

    static final String SCOPE = "baobab-snapshot";
    static final int FORMAT = 2;
    static final String MANIFEST = "manifest.json";
    private static final String PARTIAL = ".partial";

    private Backups() {
    }

    @Command(name = "backup", description = "Save the database, uploaded files and site keys to a backup folder.")
    static final class Backup implements Callable<Integer> {
        @Option(names = {"-o", "--output"}, description = "The folder to write (default: .baobab/backups/baobab-<time>). Unchanged files are linked from the newest backup beside it.")
        Path output;

        @Option(names = "--no-files", description = "Leave the uploaded files out.")
        boolean noFiles;

        @Option(names = "--encrypt", description = "Encrypt it with a passphrase (from BAOBAB_BACKUP_PASSPHRASE, or asked for). Backups are always encrypted when that variable is set.")
        boolean encrypt;

        @Override
        public Integer call() {
            Workspace workspace = Workspace.current();
            char[] passphrase = encrypt ? BackupCipher.passphrase(true) : BackupCipher.fromEnvironment();
            Path folder = workspace.exclusively(() -> create(workspace, Database.of(workspace), output, !noFiles, passphrase));
            Terminal.ok("Backed up to " + folder);
            return 0;
        }
    }

    @Command(name = "restore", description = "Put back a backup made with `baobab backup`, replacing the current data. Baobab must be stopped.")
    static final class Restore implements Callable<Integer> {
        @Parameters(paramLabel = "FOLDER", description = "The backup folder.")
        Path folder;

        @Option(names = {"-y", "--yes"}, description = "Do not ask for confirmation.")
        boolean yes;

        @Override
        public Integer call() {
            Workspace workspace = Workspace.current();
            return workspace.exclusively(() -> {
                requireStopped(workspace, "restoring");
                Path backup = folder.toAbsolutePath().normalize();
                if (!yes && !Terminal.confirm("Replace this workspace's data with " + backup.getFileName() + "?", false, "--yes")) {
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
        return create(workspace, database, output, withFiles, BackupCipher.fromEnvironment());
    }

    static Path create(Workspace workspace, Database database, Path output, boolean withFiles, char[] passphrase) {
        if (!database.isH2() && !database.isPostgres()) throw new BaobabConfigurationException("Only H2 files and PostgreSQL can be backed up.");
        if (database.isH2()) requireStopped(workspace, "backing up the local database");
        Instant started = Instant.now();
        Path folder = output != null ? output.toAbsolutePath().normalize()
                : unique(workspace.dataDir().resolve("backups/baobab-" + LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss"))));
        if (Files.exists(folder)) throw new BaobabValidationException(folder + " already exists: choose a new folder for the backup.");
        Path partial = folder.resolveSibling(folder.getFileName() + PARTIAL);
        Path staging = workspace.dataDir().resolve("staging/backup-" + UUID.randomUUID().toString().substring(0, 8));
        Path files = workspace.dataDir().resolve("files");
        try {
            Files.createDirectories(folder.getParent());
            if (output == null) ownerOnly(folder.getParent(), "rwx------");
            Previous previous = withFiles ? Previous.newest(folder.getParent()) : null;
            BackupCipher.Sealer sealer = sealer(passphrase, previous);
            Path linkFrom = previous != null && previous.encrypted() == (sealer != null) && (sealer == null || sealer.salt().equals(previous.salt()))
                    ? previous.folder().resolve(BackupFiles.FOLDER) : null;
            PostgresTools tools = database.isPostgres() ? PostgresTools.of(database) : null;
            long databaseBytes = database.isPostgres() ? PostgresTools.size(database) : Shell.size(database.h2File());
            long fileBytes = withFiles ? BackupFiles.bytesToCopy(files, linkFrom, sealer) : 0;
            requireSpace(folder.getParent(), databaseBytes, fileBytes, sealer != null);
            Terminal.say("Backing up a " + human(databaseBytes) + " database" + (withFiles ? " and " + human(fileBytes) + " of new or changed files" : "")
                    + (tools != null ? ", " + PostgresBackup.jobs() + " parallel jobs" + (tools.inContainer() ? " in a postgres:" + tools.serverMajor() + " container" : "") : "") + ".");

            Files.createDirectories(partial);
            ownerOnly(partial, "rwx------");
            Map<String, Object> manifest = new LinkedHashMap<>();
            manifest.put("scope", SCOPE);
            manifest.put("format", FORMAT);
            manifest.put("created_at", OffsetDateTime.now().toString());
            manifest.put("database", database.isH2() ? "h2" : "postgresql");
            if (tools != null) manifest.put("postgres_version", tools.serverMajor());
            manifest.put("database_bytes", databaseBytes);
            dumpDatabase(database, tools, partial.resolve("database"), staging, sealer);

            SiteKeys keys = new SiteKeys(workspace);
            manifest.put("secret_key_id", keys.currentId());
            for (Map.Entry<String, String> key : keys.keyring().entrySet()) {
                writeText(partial.resolve("keys/" + key.getKey() + ".key"), key.getValue() + "\n", sealer);
            }
            manifest.put("files_included", withFiles);
            if (withFiles) {
                BackupFiles.Result copied = BackupFiles.copy(files, partial.resolve(BackupFiles.FOLDER), linkFrom, sealer);
                manifest.put("files_copied", copied.copied());
                manifest.put("files_linked", copied.linked());
                if (linkFrom != null) manifest.put("files_linked_from", previous.folder().getFileName().toString());
            }
            manifest.put("encrypted", sealer != null);
            if (sealer != null) {
                manifest.put("cipher_salt", sealer.salt());
                manifest.put("cipher_check", sealer.check());
            }
            Files.writeString(partial.resolve(MANIFEST), BaobabJsonUtils.toPrettyJson(manifest) + "\n");
            Files.move(partial, folder, StandardCopyOption.ATOMIC_MOVE);
            Terminal.say("Done in " + took(started) + ".");
            return folder;
        } catch (IOException error) {
            throw new UncheckedIOException(error);
        } finally {
            AppSources.delete(staging);
            if (Files.exists(partial)) AppSources.delete(partial);
        }
    }

    private static void dumpDatabase(Database database, PostgresTools tools, Path target, Path staging, BackupCipher.Sealer sealer) throws IOException {
        Files.createDirectories(target);
        // An encrypted backup is dumped to staging first, then sealed file by file into the backup.
        Path into = sealer == null ? target : staging;
        Files.createDirectories(into);
        ownerOnly(into, "rwx------");
        if (tools != null) PostgresBackup.dump(tools, into.resolve(PostgresBackup.FOLDER), staging.resolveSibling(staging.getFileName() + "-pg_dump.log"));
        else H2Backup.dump(database, into.resolve(H2Backup.FILE));
        if (sealer != null) BackupFiles.copy(staging, target, null, sealer);
    }

    static void restore(Workspace workspace, Path backup) {
        restore(workspace, Database.of(workspace), backup);
    }

    static void restore(Workspace workspace, Database database, Path backup) {
        restore(workspace, database, backup, null);
    }

    /** {@code passphrase} opens an encrypted backup; null asks for it (or reads BAOBAB_BACKUP_PASSPHRASE) when needed. */
    static void restore(Workspace workspace, Database database, Path backup, char[] passphrase) {
        Map<String, Object> manifest = manifest(backup);
        boolean encrypted = Boolean.TRUE.equals(manifest.get("encrypted"));
        BackupCipher.Opener opener = encrypted ? new BackupCipher.Opener(passphrase != null ? passphrase : BackupCipher.passphrase(false)) : null;
        String kind = String.valueOf(manifest.get("database"));
        if (database.isPostgres() != "postgresql".equals(kind)) {
            throw new BaobabValidationException(backup.getFileName() + " holds a" + ("h2".equals(kind) ? "n H2" : " PostgreSQL") + " database, but this site uses "
                    + (database.isPostgres() ? "PostgreSQL" : "H2") + ". Move the data with an export and import instead.");
        }
        SiteKeys keys = new SiteKeys(workspace);
        Path work = workspace.dataDir().resolve("staging/restore-" + UUID.randomUUID().toString().substring(0, 8));
        Path files = workspace.dataDir().resolve("files");
        Path restoredFiles = workspace.dataDir().resolve("restoring-files-" + work.getFileName());
        List<Runnable> undo = new ArrayList<>();
        boolean keep = false;
        try {
            Files.createDirectories(work);
            ownerOnly(work.getParent(), "rwx------");
            ownerOnly(work, "rwx------");
            Map<String, String> carried = carriedKeys(backup.resolve("keys"), work, opener);
            String needed = manifest.get("secret_key_id") instanceof String id ? id : null;
            keys.check(carried, needed);
            Path dump = backup.resolve("database");
            if (encrypted) {
                BackupFiles.restore(dump, work.resolve("database"), opener);
                dump = work.resolve("database");
            }
            // Everything slow or likely to fail first. The database goes last: it changes in one step, or not at all.
            Runnable switchDatabase = database.isPostgres()
                    ? PostgresBackup.stage(PostgresTools.of(database), database, dump.resolve(PostgresBackup.FOLDER), work, undo)
                    : H2Backup.stage(database, dump.resolve(H2Backup.FILE), work);
            if (Boolean.TRUE.equals(manifest.get("files_included"))) {
                BackupFiles.restore(backup.resolve(BackupFiles.FOLDER), restoredFiles, opener);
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
            keys.install(carried, needed);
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

    /** A backup's manifest; refuses anything else, including the single-file backups of earlier versions. */
    static Map<String, Object> manifest(Path backup) {
        Path file = backup.resolve(MANIFEST);
        if (!Files.isDirectory(backup) || !Files.isRegularFile(file)) {
            throw new BaobabValidationException(backup + " is not a Baobab backup folder." + (Files.isRegularFile(backup)
                    ? " Single-file backups were made by an earlier Baobab: restore it with that version, then back up again." : ""));
        }
        try {
            Map<String, Object> manifest = BaobabJsonUtils.toMap(Files.readString(file));
            if (!SCOPE.equals(manifest.get("scope")) || !(manifest.get("format") instanceof Number format) || format.intValue() != FORMAT) {
                throw new BaobabValidationException(backup + " is not a backup this version of Baobab can restore.");
            }
            return manifest;
        } catch (IOException | RuntimeException unreadable) {
            if (unreadable instanceof BaobabValidationException known) throw known;
            throw new BaobabValidationException(backup + " has an unreadable manifest.");
        }
    }

    /** The newest complete backup beside a new one, to link unchanged files from. */
    private record Previous(Path folder, boolean encrypted, String salt, String check) {
        static Previous newest(Path parent) throws IOException {
            if (!Files.isDirectory(parent)) return null;
            try (Stream<Path> folders = Files.list(parent)) {
                return folders.filter(Files::isDirectory).filter(folder -> !folder.getFileName().toString().endsWith(PARTIAL))
                        .map(folder -> {
                            try {
                                Map<String, Object> manifest = manifest(folder);
                                if (!Boolean.TRUE.equals(manifest.get("files_included"))) return null;
                                return Map.entry(String.valueOf(manifest.get("created_at")), new Previous(folder, Boolean.TRUE.equals(manifest.get("encrypted")),
                                        (String) manifest.get("cipher_salt"), (String) manifest.get("cipher_check")));
                            } catch (RuntimeException notABackup) {
                                return null;
                            }
                        })
                        .filter(java.util.Objects::nonNull)
                        .max(Comparator.comparing(entry -> OffsetDateTime.parse(entry.getKey())))
                        .map(Map.Entry::getValue).orElse(null);
            }
        }
    }

    /** The same key as the previous backup when the passphrase is the same, so its files can be linked; else a new one. */
    private static BackupCipher.Sealer sealer(char[] passphrase, Previous previous) {
        if (passphrase == null) return null;
        BackupCipher.Sealer same = previous != null && previous.encrypted() ? BackupCipher.sealer(passphrase, previous.salt(), previous.check()) : null;
        return same != null ? same : BackupCipher.sealer(passphrase);
    }

    /**
     * Refuses to start without room for the backup: a compressed dump is rarely more than half the database, and an
     * encrypted one is written twice (dumped, then sealed); new or changed files are copied whole.
     */
    private static void requireSpace(Path folder, long databaseBytes, long fileBytes, boolean encrypted) throws IOException {
        long needed = databaseBytes / 2 * (encrypted ? 2 : 1) + fileBytes;
        long free = Files.getFileStore(folder).getUsableSpace();
        if (needed > free) {
            throw new BaobabValidationException("Not enough disk space for the backup in " + folder + ": it needs about " + human(needed) + " and "
                    + human(free) + " is free. Free some space, or write it elsewhere with --output.");
        }
    }

    private static Map<String, String> carriedKeys(Path folder, Path work, BackupCipher.Opener opener) throws IOException {
        Map<String, String> keys = new LinkedHashMap<>();
        if (!Files.isDirectory(folder)) return keys;
        try (Stream<Path> files = Files.list(folder)) {
            for (Path file : files.sorted().toList()) {
                String name = file.getFileName().toString();
                boolean sealed = name.endsWith(BackupFiles.SEALED);
                if (sealed) name = name.substring(0, name.length() - BackupFiles.SEALED.length());
                if (!name.endsWith(".key")) continue;
                Path plain = file;
                if (sealed) {
                    plain = work.resolve("key-" + UUID.randomUUID());
                    BackupCipher.decrypt(file, plain, opener);
                }
                keys.put(name.substring(0, name.length() - 4), Files.readString(plain, StandardCharsets.US_ASCII).strip());
                if (sealed) Files.delete(plain);
            }
        }
        return keys;
    }

    private static void writeText(Path file, String text, BackupCipher.Sealer sealer) throws IOException {
        Files.createDirectories(file.getParent());
        Path target = sealer == null ? file : file.resolveSibling(file.getFileName() + BackupFiles.SEALED);
        try (OutputStream raw = Files.newOutputStream(target); OutputStream out = sealer == null ? raw : BackupCipher.encrypting(raw, sealer);
             InputStream in = new java.io.ByteArrayInputStream(text.getBytes(StandardCharsets.US_ASCII))) {
            in.transferTo(out);
        }
        ownerOnly(target, "rw-------");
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

    private static Path unique(Path path) {
        Path candidate = path;
        for (int i = 1; Files.exists(candidate) || Files.exists(candidate.resolveSibling(candidate.getFileName() + PARTIAL)); i++) {
            candidate = path.resolveSibling(path.getFileName() + "_" + i);
        }
        return candidate;
    }

    static String human(long bytes) {
        if (bytes < 1024 * 1024) return Math.max(1, bytes / 1024) + " KB";
        if (bytes < 1024L * 1024 * 1024) return String.format(java.util.Locale.ROOT, "%.1f MB", bytes / 1048576.0);
        return String.format(java.util.Locale.ROOT, "%.1f GB", bytes / 1073741824.0);
    }

    private static String took(Instant started) {
        Duration duration = Duration.between(started, Instant.now());
        return duration.toMinutes() > 0 ? duration.toMinutes() + "m " + duration.toSecondsPart() + "s" : duration.toSeconds() + "." + duration.toMillisPart() / 100 + "s";
    }

    /** Backups and their staging dumps hold the whole database and the site keys: readable by this account only. */
    static void ownerOnly(Path path, String permissions) {
        try {
            if (path.getFileSystem().supportedFileAttributeViews().contains("posix")) {
                Files.setPosixFilePermissions(path, java.nio.file.attribute.PosixFilePermissions.fromString(permissions));
            }
        } catch (java.io.IOException | UnsupportedOperationException ignored) {
            // The folder's own access applies where permissions cannot be set.
        }
    }
}
