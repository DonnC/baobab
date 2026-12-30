package com.baobab.cli;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.FileTime;

/**
 * The uploaded files in a backup, copied incrementally: a file whose path, size and modification time match the
 * previous backup's copy is hard-linked to it instead of copied again, so a backup of a large file store costs only
 * what changed, and every backup is still complete on its own. Copies keep the original's modification time, which is
 * what the next backup compares. Files are walked one at a time, so millions of them use no more memory than one.
 */
final class BackupFiles {

    static final String FOLDER = "files";
    static final String SEALED = ".enc";

    private BackupFiles() {
    }

    /** What a backup of {@code source} did: files copied, files linked from the previous backup, and bytes copied. */
    record Result(long copied, long linked, long bytes) {
    }

    /** The bytes a backup would have to copy: everything not linkable from {@code previous}. */
    static long bytesToCopy(Path source, Path previous, BackupCipher.Sealer sealer) {
        long[] bytes = {0};
        walk(source, (file, attributes) -> {
            if (linkable(source, file, attributes, previous, sealer) == null) bytes[0] += attributes.size();
        });
        return bytes[0];
    }

    /**
     * Copies {@code source} into {@code target}, linking unchanged files from {@code previous} (a folder of the same
     * kind, or null). {@code sealer} encrypts each copy; linking happens only between backups sealed with the same key.
     */
    static Result copy(Path source, Path target, Path previous, BackupCipher.Sealer sealer) {
        long[] counts = {0, 0, 0};
        walk(source, (file, attributes) -> {
            Path relative = source.relativize(file);
            Path copy = target.resolve(relative + (sealer != null ? SEALED : ""));
            Files.createDirectories(copy.getParent());
            Path same = linkable(source, file, attributes, previous, sealer);
            if (same != null) {
                try {
                    Files.createLink(copy, same);
                    counts[1]++;
                    return;
                } catch (IOException | UnsupportedOperationException otherDisk) {
                    // Another disk, or no hard links here: copy it instead.
                }
            }
            write(file, copy, sealer);
            Files.setLastModifiedTime(copy, attributes.lastModifiedTime());
            Backups.ownerOnly(copy, "rw-------");
            counts[0]++;
            counts[2] += attributes.size();
        });
        return new Result(counts[0], counts[1], counts[2]);
    }

    /** Puts a backup's files into {@code target}, opening sealed ones with {@code opener}. */
    static void restore(Path backup, Path target, BackupCipher.Opener opener) {
        walk(backup, (file, attributes) -> {
            String name = backup.relativize(file).toString();
            boolean sealed = name.endsWith(SEALED);
            Path restored = target.resolve(sealed ? name.substring(0, name.length() - SEALED.length()) : name);
            Files.createDirectories(restored.getParent());
            if (sealed) {
                if (opener == null) throw new IllegalStateException("An encrypted file needs the backup passphrase: " + name);
                BackupCipher.decrypt(file, restored, opener);
            } else {
                // A copy, not a link: Baobab may change its files, and the backup must stay as it was.
                Files.copy(file, restored, StandardCopyOption.REPLACE_EXISTING);
            }
            Files.setLastModifiedTime(restored, attributes.lastModifiedTime());
        });
    }

    /** The previous backup's copy of {@code file} when it is the same file sealed the same way; otherwise null. */
    private static Path linkable(Path source, Path file, BasicFileAttributes attributes, Path previous, BackupCipher.Sealer sealer) {
        if (previous == null) return null;
        Path earlier = previous.resolve(source.relativize(file) + (sealer != null ? SEALED : ""));
        try {
            BasicFileAttributes old = Files.readAttributes(earlier, BasicFileAttributes.class);
            long expected = sealer != null ? BackupCipher.sealedSize(attributes.size()) : attributes.size();
            boolean same = old.isRegularFile() && old.size() == expected && sameTime(old.lastModifiedTime(), attributes.lastModifiedTime());
            return same ? earlier : null;
        } catch (IOException missing) {
            return null;
        }
    }

    /** Some file systems keep times to the second, others to the nanosecond. */
    private static boolean sameTime(FileTime one, FileTime other) {
        return one.toMillis() / 1000 == other.toMillis() / 1000;
    }

    private static void write(Path file, Path copy, BackupCipher.Sealer sealer) throws IOException {
        if (sealer == null) {
            Files.copy(file, copy, StandardCopyOption.REPLACE_EXISTING);
            return;
        }
        try (InputStream in = Files.newInputStream(file); OutputStream out = BackupCipher.encrypting(Files.newOutputStream(copy), sealer)) {
            in.transferTo(out);
        }
    }

    private interface Visit {
        void file(Path file, BasicFileAttributes attributes) throws IOException;
    }

    private static void walk(Path root, Visit visit) {
        if (!Files.isDirectory(root)) return;
        try {
            Files.walkFileTree(root, new SimpleFileVisitor<>() {
                @Override
                public FileVisitResult visitFile(Path file, BasicFileAttributes attributes) throws IOException {
                    if (attributes.isRegularFile()) visit.file(file, attributes);
                    return FileVisitResult.CONTINUE;
                }
            });
        } catch (IOException error) {
            throw new UncheckedIOException(error);
        }
    }
}
