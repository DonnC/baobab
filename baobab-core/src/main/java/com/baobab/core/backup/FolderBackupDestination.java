package com.baobab.core.backup;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

/** Backups in a folder: on the server's disk, or a network share mounted there. Files are readable by their owner only. */
public final class FolderBackupDestination implements BaobabBackupDestination {
    public static final String NAME = "folder";
    private static final String PARTIAL = ".partial";

    private final Path folder;

    public FolderBackupDestination(Path folder) {
        this.folder = folder.toAbsolutePath().normalize();
    }

    public Path folder() {
        return folder;
    }

    @Override
    public String name() {
        return NAME;
    }

    @Override
    public String describe() {
        return folder.toString();
    }

    @Override
    public Upload begin(String file) throws IOException {
        Files.createDirectories(folder);
        ownerOnly(folder, "rwx------");
        Path target = resolve(file);
        Path partial = target.resolveSibling(target.getFileName() + PARTIAL);
        OutputStream out = Files.newOutputStream(partial);
        ownerOnly(partial, "rw-------");
        return new Upload() {
            private boolean committed;

            @Override
            public OutputStream stream() {
                return out;
            }

            @Override
            public void commit() throws IOException {
                out.close();
                Files.move(partial, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
                committed = true;
            }

            @Override
            public void close() throws IOException {
                if (committed) return;
                try {
                    out.close();
                } finally {
                    Files.deleteIfExists(partial);
                }
            }
        };
    }

    @Override
    public InputStream open(String file) throws IOException {
        return Files.newInputStream(resolve(file));
    }

    @Override
    public List<Stored> list() throws IOException {
        List<Stored> stored = new ArrayList<>();
        if (!Files.isDirectory(folder)) return stored;
        try (Stream<Path> files = Files.list(folder)) {
            for (Path file : files.filter(Files::isRegularFile).filter(file -> !file.getFileName().toString().endsWith(PARTIAL)).toList()) {
                BasicFileAttributes attributes = Files.readAttributes(file, BasicFileAttributes.class);
                stored.add(new Stored(file.getFileName().toString(), attributes.size(), attributes.lastModifiedTime().toInstant()));
            }
        }
        return stored;
    }

    @Override
    public void delete(String file) throws IOException {
        Files.deleteIfExists(resolve(file));
    }

    @Override
    public long usableSpace() {
        try {
            Path existing = folder;
            while (existing != null && !Files.exists(existing)) existing = existing.getParent();
            return existing == null ? -1 : Files.getFileStore(existing).getUsableSpace();
        } catch (IOException unknown) {
            return -1;
        }
    }

    /** A name in this folder only: never a path that leaves it. */
    private Path resolve(String file) {
        Path resolved = folder.resolve(file).normalize();
        if (!resolved.getParent().equals(folder) || file.contains("/") || file.contains("\\")) {
            throw new IllegalArgumentException("Not a backup file name: " + file);
        }
        return resolved;
    }

    static void ownerOnly(Path path, String permissions) {
        try {
            if (path.getFileSystem().supportedFileAttributeViews().contains("posix")) {
                Files.setPosixFilePermissions(path, PosixFilePermissions.fromString(permissions));
            }
        } catch (IOException | UnsupportedOperationException ignored) {
            // The folder's own access applies where permissions cannot be set.
        }
    }
}
