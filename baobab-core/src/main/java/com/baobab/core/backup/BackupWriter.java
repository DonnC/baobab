package com.baobab.core.backup;

import com.baobab.core.exception.BaobabConfigurationException;
import com.baobab.core.exception.BaobabValidationException;
import com.github.luben.zstd.ZstdInputStream;
import com.github.luben.zstd.ZstdOutputStream;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.FilterInputStream;
import java.io.FilterOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.PipedInputStream;
import java.io.PipedOutputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.LongConsumer;
import java.util.function.Supplier;
import java.util.stream.Stream;

/**
 * Makes one backup archive, {@code baobab-<time>.tar.zst}: the whole database, the site keys and the uploaded files,
 * written as one stream to a {@link BaobabBackupDestination}. The database is complete in every archive. Uploaded files
 * are complete every {@code fullEveryDays}; in between, an archive holds only the files that changed since the
 * previous one and lists the rest with the older archive that holds them, so a month of nightly backups of a large
 * file store costs about one copy of it plus what changed. A restore never needs more than that week of archives.
 *
 * <pre>{@code
 * BackupManifest made = BackupWriter.to(new FolderBackupDestination(folder))
 *         .postgres(database).files(filesFolder).keys(keyring, currentKeyId).passphrase(passphrase)
 *         .log(message -> logger.info(message)).write();
 * }</pre>
 */
public final class BackupWriter {

    private static final DateTimeFormatter NAME = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss").withZone(ZoneOffset.UTC);
    private static final String FILES = "files/";

    private final BaobabBackupDestination destination;
    private BackupDatabase database;
    private Supplier<Connection> h2Connection;
    private Path files;
    private Map<String, String> keys = Map.of();
    private String currentKeyId;
    private char[] passphrase;
    private int fullEveryDays = 7;
    private boolean allFiles;
    private Path staging;
    private BackupLog log = BackupLog.SILENT;
    private String trigger;
    private LongConsumer makeRoom = needed -> { };

    private BackupWriter(BaobabBackupDestination destination) {
        this.destination = destination;
    }

    public static BackupWriter to(BaobabBackupDestination destination) {
        return new BackupWriter(destination);
    }

    /** A PostgreSQL database, dumped with pg_dump while it runs. */
    public BackupWriter postgres(BackupDatabase database) {
        this.database = database;
        return this;
    }

    /** An H2 database, written through {@code connection}: the server's own, or one the command line opened. */
    public BackupWriter h2(BackupDatabase database, Supplier<Connection> connection) {
        this.database = database;
        this.h2Connection = connection;
        return this;
    }

    /** The uploaded files folder; leave it out to back up without files. */
    public BackupWriter files(Path files) {
        this.files = files;
        return this;
    }

    /** The site keys, by id, as their base64 text; {@code current} encrypts new values. */
    public BackupWriter keys(Map<String, String> keys, String current) {
        this.keys = keys == null ? Map.of() : keys;
        this.currentKeyId = current;
        return this;
    }

    /** Encrypts every entry but the manifest; null writes a plain backup. */
    public BackupWriter passphrase(char[] passphrase) {
        this.passphrase = passphrase;
        return this;
    }

    public BackupWriter fullEveryDays(int days) {
        this.fullEveryDays = Math.max(1, days);
        return this;
    }

    /** Puts every uploaded file in this archive, whatever the previous backup holds. */
    public BackupWriter allFiles(boolean all) {
        this.allFiles = all;
        return this;
    }

    /** Where the database dump is written before it goes into the archive (default: a temporary folder). */
    public BackupWriter staging(Path staging) {
        this.staging = staging;
        return this;
    }

    public BackupWriter log(BackupLog log) {
        this.log = log == null ? BackupLog.SILENT : log;
        return this;
    }

    /** Who asked for it, for the manifest: such as {@code schedule} or {@code command line}. */
    public BackupWriter trigger(String trigger) {
        this.trigger = trigger;
        return this;
    }

    /**
     * Called with the bytes the backup needs when the destination has less free space, before anything is written:
     * the server removes old backups there. When there is still too little, the backup is refused.
     */
    public BackupWriter makeRoom(LongConsumer makeRoom) {
        this.makeRoom = makeRoom == null ? needed -> { } : makeRoom;
        return this;
    }

    public BackupManifest write() {
        if (database == null) throw new IllegalStateException("Say which database to back up");
        Instant started = Instant.now();
        String name = uniqueName("baobab-" + NAME.format(started));
        Path work = (staging != null ? staging : Path.of(System.getProperty("java.io.tmpdir"))).resolve("backup-" + UUID.randomUUID().toString().substring(0, 8));
        try {
            Files.createDirectories(work);
            FolderBackupDestination.ownerOnly(work, "rwx------");
            BackupCipher.Sealer sealer = passphrase == null ? null : BackupCipher.sealer(passphrase);

            // 1. Which files changed since the previous backup, in one pass over its index and the files on disk.
            BackupManifest previous = files == null ? null : previous(sealer != null);
            boolean full = allFiles || previous == null || !previous.filesIncluded() || previous.encrypted() != (sealer != null)
                    || chainStart(previous).isBefore(started.minus(Duration.ofDays(fullEveryDays)));
            Path index = work.resolve(BackupIndex.ENTRY);
            long[] counts = indexFiles(name, full ? null : previous, index);
            List<String> needs = full || files == null ? List.of() : chain(previous);

            // 2. Room for it, before anything slow.
            long databaseBytes = database.isPostgres() ? PostgresTools.size(database) : sizeOf(database.h2File());
            long needed = databaseBytes / 2 + counts[2] + (sealer != null ? counts[1] * 64 : 0);
            long free = destination.usableSpace();
            if (free >= 0 && free < needed) {
                makeRoom.accept(needed);
                free = destination.usableSpace();
                if (free >= 0 && free < needed) {
                    throw new BaobabValidationException("Not enough space for the backup in " + destination.describe() + ": it needs about "
                            + human(needed) + " and " + human(free) + " is free.");
                }
            }
            log.say("Backing up a " + human(databaseBytes) + " database" + (files == null ? "" : full
                    ? " and all " + counts[0] + " uploaded files (" + human(counts[2]) + ")"
                    : " and " + counts[1] + " new or changed uploaded files (" + human(counts[2]) + "); the other " + (counts[0] - counts[1]) + " are in earlier backups")
                    + " to " + destination.describe() + ".");

            // 3. The database, dumped to the staging folder.
            Path dump = work.resolve("database");
            Files.createDirectories(dump);
            int postgresVersion = 0;
            if (database.isPostgres()) {
                PostgresTools tools = PostgresTools.of(database);
                postgresVersion = tools.serverMajor();
                if (tools.inContainer()) log.say("Running pg_dump in a postgres:" + postgresVersion + " container, as this machine has no matching tools.");
                PostgresBackup.dump(tools, dump.resolve(PostgresBackup.FOLDER), work.resolve("pg_dump.log"));
            } else if (h2Connection != null) {
                try (Connection connection = h2Connection.get()) {
                    H2Backup.dump(connection, dump.resolve(H2Backup.FILE));
                }
            } else {
                H2Backup.dump(database, dump.resolve(H2Backup.FILE));
            }

            BackupManifest manifest = new BackupManifest(name, started, database.isPostgres() ? "postgresql" : "h2", postgresVersion, databaseBytes,
                    files != null, full, counts[0], counts[1], counts[2], needs, sealer != null, currentKeyId, List.copyOf(keys.keySet()), trigger, 0);

            // 4. One stream to the destination: manifest, index, keys, database, files.
            long archiveBytes;
            try (BaobabBackupDestination.Upload upload = destination.begin(manifest.archive())) {
                CountingStream counted = new CountingStream(upload.stream());
                ZstdOutputStream zstd = new ZstdOutputStream(new BufferedOutputStream(counted, 1 << 16), 3);
                try {
                    zstd.setWorkers(Math.max(0, Math.min(4, Runtime.getRuntime().availableProcessors() - 1)));
                } catch (RuntimeException single) {
                    // Older native builds compress on one thread.
                }
                try (BackupTar.Writer tar = new BackupTar.Writer(zstd)) {
                    byte[] json = manifest.toJson().getBytes(StandardCharsets.UTF_8);
                    put(tar, BackupManifest.ENTRY, new ByteArrayInputStream(json), json.length, started.toEpochMilli(), null);
                    putFile(tar, BackupIndex.ENTRY, index, sealer);
                    for (Map.Entry<String, String> key : keys.entrySet()) {
                        byte[] text = (key.getValue() + "\n").getBytes(StandardCharsets.US_ASCII);
                        put(tar, "keys/" + key.getKey() + ".key", new ByteArrayInputStream(text), text.length, started.toEpochMilli(), sealer);
                    }
                    try (Stream<Path> dumped = Files.walk(dump)) {
                        for (Path file : dumped.filter(Files::isRegularFile).sorted().toList()) {
                            putFile(tar, "database/" + dump.relativize(file).toString().replace(File.separatorChar, '/'), file, sealer);
                        }
                    }
                    if (files != null) {
                        long changing = copyFiles(tar, name, index, sealer);
                        if (changing > 0) log.warn(changing + " file(s) changed while being backed up; they are saved as they were when the backup began, and the next backup copies them again.");
                    }
                }
                upload.commit();
                archiveBytes = counted.count;
            }
            BackupManifest stored = manifest.withArchiveBytes(archiveBytes);
            try (BaobabBackupDestination.Upload sidecar = destination.begin(name + BackupManifest.SIDECAR)) {
                sidecar.stream().write(stored.toJson().getBytes(StandardCharsets.UTF_8));
                sidecar.commit();
            }
            log.say("Saved " + stored.archive() + " (" + human(archiveBytes) + ") in " + took(started) + ".");
            return stored;
        } catch (IOException error) {
            throw new UncheckedIOException(error);
        } catch (SQLException error) {
            throw new BaobabConfigurationException("Reading the database failed: " + error.getMessage(), error);
        } finally {
            delete(work);
        }
    }

    /** {@code base}, or {@code base-2} and on when a backup of that second is already stored. */
    private String uniqueName(String base) {
        try {
            Set<String> taken = new HashSet<>();
            for (BaobabBackupDestination.Stored stored : destination.list()) taken.add(stored.file());
            String name = base;
            for (int i = 2; taken.contains(name + BackupManifest.ARCHIVE) || taken.contains(name + BackupManifest.SIDECAR); i++) name = base + "-" + i;
            return name;
        } catch (IOException unreadable) {
            return base + "-" + UUID.randomUUID().toString().substring(0, 4);
        }
    }

    /** The newest stored backup with a readable manifest, or null. */
    private BackupManifest previous(boolean encrypted) throws IOException {
        return BackupCatalog.read(destination).stream().filter(BackupManifest::filesIncluded)
                .max(Comparator.comparing(BackupManifest::createdAt)).orElse(null);
    }

    /** When the full archive {@code manifest} builds on was made. */
    private Instant chainStart(BackupManifest manifest) throws IOException {
        if (manifest.filesFull() || manifest.needs().isEmpty()) return manifest.createdAt();
        String first = manifest.needs().getFirst();
        return BackupCatalog.read(destination).stream().filter(m -> m.name().equals(first)).map(BackupManifest::createdAt)
                .findFirst().orElse(Instant.EPOCH);
    }

    /** The archives a backup built on {@code previous} needs: previous's own, then previous itself. */
    private static List<String> chain(BackupManifest previous) {
        List<String> needs = new ArrayList<>(previous.filesFull() ? List.of() : previous.needs());
        needs.add(previous.name());
        return needs;
    }

    /**
     * Writes this backup's index from the files on disk and the previous backup's index: [files, files in this
     * archive, bytes in this archive]. With no previous index, every file is in this archive.
     */
    private long[] indexFiles(String name, BackupManifest previous, Path index) throws IOException {
        long[] counts = {0, 0, 0};
        try (BackupIndex.Writer out = new BackupIndex.Writer(Files.newOutputStream(index));
             BackupIndex.Reader before = previous == null ? BackupIndex.Reader.empty() : previousIndex(previous)) {
            if (files == null) return counts;
            BackupIndex.walk(files, found -> {
                while (before.peek() != null && before.peek().path().compareTo(found.path()) < 0) before.take();
                BackupIndex.Line old = before.peek() != null && before.peek().path().equals(found.path()) ? before.take() : null;
                boolean same = old != null && old.size() == found.size() && BackupIndex.sameTime(old.modifiedMillis(), found.modifiedMillis());
                out.write(new BackupIndex.Line(found.path(), found.size(), found.modifiedMillis(), same ? old.holder() : name));
                counts[0]++;
                if (!same) {
                    counts[1]++;
                    counts[2] += found.size();
                }
            });
        }
        return counts;
    }

    /** The previous backup's index, read from the start of its archive. */
    private BackupIndex.Reader previousIndex(BackupManifest previous) {
        try {
            InputStream archive = destination.open(previous.archive());
            BackupTar.Reader tar = new BackupTar.Reader(new ZstdInputStream(new BufferedInputStream(archive, 1 << 16)));
            for (BackupTar.Entry entry = tar.next(); entry != null; entry = tar.next()) {
                if (entry.name().equals(BackupIndex.ENTRY)) return readerClosing(entry.stream(), tar);
                if (entry.name().equals(BackupIndex.ENTRY + BackupArchive.SEALED)) {
                    if (passphrase == null) break;
                    PipedInputStream plain = new PipedInputStream(1 << 16);
                    PipedOutputStream feed = new PipedOutputStream(plain);
                    BackupCipher.Opener opener = new BackupCipher.Opener(passphrase);
                    InputStream sealed = entry.stream();
                    Thread.ofVirtual().start(() -> {
                        try (feed) {
                            BackupCipher.decrypt(sealed, feed, opener, previous.archive());
                        } catch (IOException | RuntimeException failed) {
                            // The reader then sees the stream end early and the backup copies every file.
                        }
                    });
                    return readerClosing(plain, tar);
                }
                if (entry.name().startsWith("keys/") || entry.name().startsWith("database/")) break;
            }
            tar.close();
        } catch (IOException | RuntimeException unreadable) {
            log.warn("The previous backup " + previous.archive() + " could not be read, so this one copies every file.");
        }
        return BackupIndex.Reader.empty();
    }

    private static BackupIndex.Reader readerClosing(InputStream in, BackupTar.Reader tar) throws IOException {
        return new BackupIndex.Reader(new FilterInputStream(in) {
            @Override public void close() throws IOException {
                tar.close();
            }
        });
    }

    /** Puts the files this archive holds, in index order; returns how many changed while being copied. */
    private long copyFiles(BackupTar.Writer tar, String name, Path index, BackupCipher.Sealer sealer) throws IOException {
        long changing = 0, sealed = 0;
        try (BackupIndex.Reader lines = new BackupIndex.Reader(Files.newInputStream(index))) {
            for (BackupIndex.Line line = lines.take(); line != null; line = lines.take()) {
                if (!line.holder().equals(name)) continue;
                Path file = files.resolve(line.path());
                InputStream in;
                try {
                    in = Files.newInputStream(file);
                } catch (IOException gone) {
                    in = InputStream.nullInputStream();
                    changing++;
                }
                // Encrypted backups name file entries by their place only: tar names are not encrypted.
                String entry = sealer == null ? FILES + line.path() : FILES + (++sealed);
                try (InputStream source = in) {
                    if (exactly(tar, entry, source, line.size(), line.modifiedMillis(), sealer)) changing++;
                }
            }
        }
        return changing;
    }

    private static void putFile(BackupTar.Writer tar, String entry, Path file, BackupCipher.Sealer sealer) throws IOException {
        try (InputStream in = Files.newInputStream(file)) {
            put(tar, entry, in, Files.size(file), Files.getLastModifiedTime(file).toMillis(), sealer);
        }
    }

    private static void put(BackupTar.Writer tar, String entry, InputStream in, long size, long modified, BackupCipher.Sealer sealer) throws IOException {
        exactly(tar, entry, in, size, modified, sealer);
    }

    /**
     * Writes exactly {@code size} bytes of {@code in}: a file that grew is cut at its size when the backup began, one
     * that shrank is padded. Returns true when it had changed.
     */
    private static boolean exactly(BackupTar.Writer tar, String entry, InputStream in, long size, long modified, BackupCipher.Sealer sealer) throws IOException {
        long entrySize = sealer == null ? size : BackupCipher.sealedSize(size);
        String entryName = sealer == null ? entry : entry + BackupArchive.SEALED;
        boolean changed = false;
        try (OutputStream raw = tar.entry(entryName, entrySize, modified); OutputStream out = sealer == null ? raw : BackupCipher.encrypting(raw, sealer)) {
            byte[] buffer = new byte[1 << 16];
            long left = size;
            while (left > 0) {
                int read = in.read(buffer, 0, (int) Math.min(buffer.length, left));
                if (read < 0) {
                    changed = true;
                    Arrays.fill(buffer, (byte) 0);
                    while (left > 0) {
                        int n = (int) Math.min(buffer.length, left);
                        out.write(buffer, 0, n);
                        left -= n;
                    }
                    break;
                }
                out.write(buffer, 0, read);
                left -= read;
            }
            if (in.read() >= 0) changed = true;
        }
        return changed;
    }

    private static long sizeOf(Path file) {
        try {
            return file != null && Files.exists(file) ? Files.size(file) : 0;
        } catch (IOException unknown) {
            return 0;
        }
    }

    static String human(long bytes) {
        if (bytes < 1024 * 1024) return Math.max(1, bytes / 1024) + " KB";
        if (bytes < 1024L * 1024 * 1024) return String.format(Locale.ROOT, "%.1f MB", bytes / 1048576.0);
        return String.format(Locale.ROOT, "%.1f GB", bytes / 1073741824.0);
    }

    private static String took(Instant started) {
        Duration duration = Duration.between(started, Instant.now());
        return duration.toMinutes() > 0 ? duration.toMinutes() + "m " + duration.toSecondsPart() + "s" : duration.toSeconds() + "." + duration.toMillisPart() / 100 + "s";
    }

    static void delete(Path path) {
        if (path == null || !Files.exists(path)) return;
        try (Stream<Path> all = Files.walk(path)) {
            for (Path each : all.sorted(Comparator.reverseOrder()).toList()) Files.deleteIfExists(each);
        } catch (IOException ignored) {
            // Leftovers in a staging folder only.
        }
    }

    private static final class CountingStream extends FilterOutputStream {
        long count;

        CountingStream(OutputStream out) {
            super(out);
        }

        @Override public void write(int b) throws IOException {
            out.write(b);
            count++;
        }

        @Override public void write(byte[] bytes, int offset, int length) throws IOException {
            out.write(bytes, offset, length);
            count += length;
        }

        @Override public void close() throws IOException {
            flush();
            // The destination's upload owns the stream it gave and closes it on commit.
        }
    }
}
