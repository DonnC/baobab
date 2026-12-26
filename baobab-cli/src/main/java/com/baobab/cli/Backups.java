package com.baobab.cli;

import com.baobab.cli.support.Shell;
import com.baobab.cli.support.Terminal;
import com.baobab.core.exception.BaobabConfigurationException;
import com.baobab.core.exception.BaobabValidationException;
import com.baobab.core.utils.BaobabJsonUtils;
import org.h2.tools.RunScript;
import org.h2.tools.Script;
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
import java.sql.SQLException;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;

/**
 * One zip holds the database, the uploaded files and the site keys. A restore changes all three or none: everything
 * that can fail is prepared first, and the database is switched last, in one step.
 */
final class Backups {

    private static final String SCOPE = "baobab-snapshot";

    private Backups() {
    }

    @Command(name = "backup", description = "Save the database, uploaded files and site keys to one zip.")
    static final class Backup implements Callable<Integer> {
        @Option(names = {"-o", "--output"}, description = "Where to write it (default: .baobab/backups/baobab-<time>.zip).")
        Path output;

        @Option(names = "--no-files", description = "Leave the uploaded files out.")
        boolean noFiles;

        @Option(names = "--encrypt", description = "Encrypt it with a passphrase (from BAOBAB_BACKUP_PASSPHRASE, or asked for). Backups are always encrypted when that variable is set.")
        boolean encrypt;

        @Override
        public Integer call() {
            Workspace workspace = Workspace.current();
            char[] passphrase = encrypt ? BackupCipher.passphrase(true) : BackupCipher.fromEnvironment();
            Path archive = workspace.exclusively(() -> create(workspace, Database.of(workspace), output, !noFiles, passphrase));
            Terminal.ok("Backed up to " + archive);
            return 0;
        }
    }

    @Command(name = "restore", description = "Put back a backup made with `baobab backup`, replacing the current data. Baobab must be stopped.")
    static final class Restore implements Callable<Integer> {
        @Parameters(paramLabel = "FILE", description = "The backup zip.")
        Path file;

        @Option(names = {"-y", "--yes"}, description = "Do not ask for confirmation.")
        boolean yes;

        @Override
        public Integer call() {
            Workspace workspace = Workspace.current();
            return workspace.exclusively(() -> {
                requireStopped(workspace, "restoring");
                Path archive = file.toAbsolutePath().normalize();
                if (!yes && !Terminal.confirm("Replace this workspace's data with " + archive.getFileName() + "?", false, "--yes")) {
                    Terminal.say("Nothing was changed.");
                    return 1;
                }
                restore(workspace, archive);
                Terminal.ok("Restored " + archive.getFileName() + ".");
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
        if (database.isH2()) requireStopped(workspace, "backing up the local database");
        String extension = passphrase == null ? ".zip" : BackupCipher.EXTENSION;
        String stem = "baobab-" + LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss"));
        Path archive = output != null ? output.toAbsolutePath().normalize() : unique(workspace.dataDir().resolve("backups/" + stem + extension));
        stem = archive.getFileName().toString().replaceFirst("\\.zip(\\.enc)?$", "");
        Path dump = workspace.dataDir().resolve("staging/" + stem + ".sql");
        SiteKeys keys = new SiteKeys(workspace);
        Map<String, Object> manifest = new LinkedHashMap<>();
        manifest.put("scope", SCOPE);
        manifest.put("created_at", OffsetDateTime.now().toString());
        manifest.put("database", database.isH2() ? "h2" : "postgresql");
        manifest.put("files_included", withFiles);
        manifest.put("secret_key_id", keys.currentId());
        manifest.put("encrypted", passphrase != null);
        try {
            Files.createDirectories(archive.getParent());
            Files.createDirectories(dump.getParent());
            ownerOnly(dump.getParent(), "rwx------");
            if (output == null) ownerOnly(archive.getParent(), "rwx------");
            dump(database, dump);
            OutputStream target = Files.newOutputStream(archive);
            ownerOnly(archive, "rw-------");
            try (OutputStream out = passphrase == null ? target : BackupCipher.encrypting(target, passphrase);
                 ZipOutputStream zip = new ZipOutputStream(out)) {
                add(zip, stem + ".sql", Files.newInputStream(dump));
                Path files = workspace.dataDir().resolve("files");
                if (withFiles && Files.isDirectory(files)) {
                    try (Stream<Path> walk = Files.walk(files)) {
                        for (Path file : walk.filter(Files::isRegularFile).sorted().toList()) {
                            add(zip, ".baobab/files/" + files.relativize(file).toString().replace('\\', '/'), Files.newInputStream(file));
                        }
                    }
                }
                for (Map.Entry<String, String> key : keys.keyring().entrySet()) {
                    add(zip, "keys/" + key.getKey() + ".key", stream(key.getValue() + "\n"));
                }
                add(zip, stem + ".json", stream(BaobabJsonUtils.toPrettyJson(manifest) + "\n"));
            }
            if (archive.getFileSystem().supportedFileAttributeViews().contains("posix")) {
                // It holds the database and the site keys.
                Files.setPosixFilePermissions(archive, java.nio.file.attribute.PosixFilePermissions.fromString("rw-------"));
            }
            return archive;
        } catch (IOException error) {
            throw new UncheckedIOException(error);
        } finally {
            dump.toFile().delete();
        }
    }

    static void restore(Workspace workspace, Path archive) {
        restore(workspace, Database.of(workspace), archive);
    }

    static void restore(Workspace workspace, Database database, Path archive) {
        restore(workspace, database, archive, null);
    }

    /** {@code passphrase} opens an encrypted backup; null asks for it (or reads BAOBAB_BACKUP_PASSPHRASE) when needed. */
    static void restore(Workspace workspace, Database database, Path archive, char[] passphrase) {
        if (BackupCipher.isEncrypted(archive)) {
            // Opened into this account's own staging folder, used as a plain backup, then deleted.
            Path plain = workspace.dataDir().resolve("staging/decrypted-" + UUID.randomUUID().toString().substring(0, 8) + ".zip");
            try {
                Files.createDirectories(plain.getParent());
                ownerOnly(plain.getParent(), "rwx------");
                Files.createFile(plain);
                ownerOnly(plain, "rw-------");
                BackupCipher.decrypt(archive, plain, passphrase != null ? passphrase : BackupCipher.passphrase(false));
                restore(workspace, database, plain);
            } catch (IOException error) {
                throw new UncheckedIOException(error);
            } finally {
                plain.toFile().delete();
            }
            return;
        }
        SiteKeys keys = new SiteKeys(workspace);
        Path work = workspace.dataDir().resolve("staging/restore-" + UUID.randomUUID().toString().substring(0, 8));
        List<Runnable> undo = new ArrayList<>();
        boolean keep = false;
        try {
            Map<String, Object> manifest = manifest(archive);
            Map<String, String> carried = carriedKeys(archive);
            String needed = manifest.get("secret_key_id") instanceof String id ? id : null;
            keys.check(carried, needed);
            Files.createDirectories(work);
            ownerOnly(work.getParent(), "rwx------");
            ownerOnly(work, "rwx------");
            AppSources.extract(archive, work);
            Path dump;
            try (Stream<Path> top = Files.list(work)) {
                dump = top.filter(file -> file.toString().endsWith(".sql")).findFirst()
                        .orElseThrow(() -> new BaobabValidationException(archive + " has no database dump."));
            }
            // Everything slow or likely to fail first. The database goes last: it changes in one step, or not at all.
            Runnable switchDatabase = stage(database, dump, work);
            Path files = workspace.dataDir().resolve("files");
            Path restoredFiles = work.resolve(".baobab/files");
            if (Boolean.TRUE.equals(manifest.getOrDefault("files_included", Files.isDirectory(restoredFiles)))) {
                Path replaced = work.resolve("replaced-files");
                if (Files.exists(files)) {
                    Files.move(files, replaced);
                    undo.add(() -> move(replaced, files));
                }
                Files.createDirectories(files.getParent());
                if (Files.isDirectory(restoredFiles)) move(restoredFiles, files);
                else Files.createDirectories(files);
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
        }
    }

    /** Loads the dump where it cannot harm the current data; returns the step that puts it in place. */
    private static Runnable stage(Database database, Path dump, Path work) throws IOException {
        if (database.isPostgres()) {
            boolean createsPublic;
            try (Stream<String> lines = Files.lines(dump, StandardCharsets.UTF_8)) {
                createsPublic = lines.anyMatch(line -> line.equals("CREATE SCHEMA public;"));
            }
            // The dump replaces the database: drop the current tables in the same transaction, so a failure leaves it as it was.
            String reset = "DROP SCHEMA IF EXISTS public CASCADE;\n" + (createsPublic ? "" : "CREATE SCHEMA public;\n")
                    + "\\i '" + dump.toString().replace('\\', '/') + "'\n";
            Path script = Files.writeString(work.resolve("restore.psql"), reset);
            Path psql = Shell.require("psql", "Install the PostgreSQL client tools to restore a PostgreSQL database.");
            return () -> postgres(database, List.of(psql.toString(), database.url().substring("jdbc:".length()), "--username=" + database.username(),
                    "--set=ON_ERROR_STOP=1", "--single-transaction", "--quiet", "--file", script.toString()), work.resolve("psql.log"), "psql");
        }
        if (!database.isH2()) throw new BaobabConfigurationException("Only H2 files and PostgreSQL can be restored.");
        Path target = database.h2File();
        Files.createDirectories(target.getParent());
        // Beside the current file, so that putting it in place is a rename.
        Path staged = target.resolveSibling("restoring-" + work.getFileName());
        String options = database.url().contains(";") ? database.url().substring(database.url().indexOf(';')) : "";
        try {
            RunScript.execute("jdbc:h2:file:" + staged + options, database.username(), database.password(), dump.toString(), StandardCharsets.UTF_8, false);
        } catch (SQLException error) {
            clean(staged);
            throw new BaobabValidationException("The backup's database could not be loaded: " + error.getMessage());
        }
        Path loaded = Path.of(staged + ".mv.db");
        return () -> {
            try {
                if (Files.exists(target)) Files.move(target, work.resolve("replaced.mv.db"));
                Files.move(loaded, target, StandardCopyOption.ATOMIC_MOVE);
                clean(staged);
            } catch (IOException error) {
                throw new UncheckedIOException(error);
            }
        };
    }

    /** Removes the files H2 made for a staged database, such as its trace file. */
    private static void clean(Path staged) {
        try (Stream<Path> files = Files.list(staged.getParent())) {
            for (Path file : files.filter(f -> f.getFileName().toString().startsWith(staged.getFileName() + ".")).toList()) Files.deleteIfExists(file);
        } catch (IOException ignored) {
            // Only leftovers; the restore itself is decided.
        }
    }

    private static void dump(Database database, Path file) {
        if (database.isH2()) {
            try {
                Script.process(database.url() + ";IFEXISTS=TRUE", database.username(), database.password(), file.toString(), "", "");
            } catch (SQLException error) {
                throw new BaobabConfigurationException("Reading the local database failed: " + error.getMessage(), error);
            }
        } else if (database.isPostgres()) {
            Path pgDump = Shell.require("pg_dump", "Install the PostgreSQL client tools to back up a PostgreSQL database.");
            postgres(database, List.of(pgDump.toString(), "--dbname=" + database.url().substring("jdbc:".length()), "--username=" + database.username(),
                    "--format=plain", "--no-owner", "--no-privileges", "--file=" + file), file.resolveSibling(file.getFileName() + ".log"), "pg_dump");
        } else {
            throw new BaobabConfigurationException("Only H2 files and PostgreSQL can be backed up.");
        }
    }

    private static void postgres(Database database, List<String> command, Path log, String tool) {
        try {
            Files.createDirectories(log.getParent());
            ProcessBuilder builder = new ProcessBuilder(command).redirectErrorStream(true).redirectOutput(log.toFile());
            builder.environment().put("PGPASSWORD", database.password());
            int exit = builder.start().waitFor();
            if (exit != 0) throw new BaobabConfigurationException(tool + " failed: " + String.join("\n", Shell.tail(log, 8)));
        } catch (IOException error) {
            throw new BaobabConfigurationException("Cannot run " + tool + ": " + error.getMessage(), error);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new BaobabConfigurationException("Stopped while running " + tool + ".");
        } finally {
            log.toFile().delete();
        }
    }

    /** The manifest inside a backup; empty for backups made without one. */
    private static Map<String, Object> manifest(Path archive) {
        try (ZipFile zip = new ZipFile(archive.toFile())) {
            for (Enumeration<? extends ZipEntry> entries = zip.entries(); entries.hasMoreElements(); ) {
                ZipEntry entry = entries.nextElement();
                if (entry.getName().endsWith(".json") && !entry.getName().contains("/")) {
                    Map<String, Object> manifest = BaobabJsonUtils.toMap(new String(zip.getInputStream(entry).readAllBytes(), StandardCharsets.UTF_8));
                    if (SCOPE.equals(manifest.get("scope"))) return manifest;
                }
            }
            return Map.of();
        } catch (IOException | RuntimeException unreadable) {
            throw new BaobabValidationException(archive + " is not a readable Baobab backup.");
        }
    }

    private static Map<String, String> carriedKeys(Path archive) throws IOException {
        Map<String, String> keys = new LinkedHashMap<>();
        try (ZipFile zip = new ZipFile(archive.toFile())) {
            for (Enumeration<? extends ZipEntry> entries = zip.entries(); entries.hasMoreElements(); ) {
                ZipEntry entry = entries.nextElement();
                if (entry.getName().startsWith("keys/") && entry.getName().endsWith(".key")) {
                    keys.put(entry.getName().substring(5, entry.getName().length() - 4),
                            new String(zip.getInputStream(entry).readAllBytes(), StandardCharsets.US_ASCII).strip());
                }
            }
        }
        return keys;
    }

    private static void requireStopped(Workspace workspace, String what) {
        if (LocalServer.serving(workspace)) {
            throw new BaobabValidationException("Stop Baobab before " + what + ", so nothing writes meanwhile: baobab down");
        }
    }

    private static void add(ZipOutputStream zip, String name, InputStream content) throws IOException {
        try (content) {
            zip.putNextEntry(new ZipEntry(name));
            content.transferTo(zip);
            zip.closeEntry();
        }
    }

    private static InputStream stream(String text) {
        return new java.io.ByteArrayInputStream(text.getBytes(StandardCharsets.UTF_8));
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
        for (int i = 1; Files.exists(candidate); i++) {
            String name = path.getFileName().toString();
            int dot = name.indexOf(".zip");
            candidate = path.resolveSibling(name.substring(0, dot) + "_" + i + name.substring(dot));
        }
        return candidate;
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
