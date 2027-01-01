package com.baobab.core.backup;

import com.baobab.core.exception.BaobabValidationException;
import com.github.luben.zstd.ZstdInputStream;

import java.io.BufferedInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Reads backup archives for a restore. {@link #extract} unpacks one into a staging folder: its database dump, its
 * site keys and every uploaded file its index lists, taking each from the archive that holds it (this one or the
 * older ones it {@linkplain BackupManifest#needs needs}). Each archive is read once, from start to end.
 */
public final class BackupArchive {

    public static final String SEALED = ".enc";

    private BackupArchive() {
    }

    /** What a backup archive holds, from its first entry. */
    public static BackupManifest manifest(Path archive) {
        try (BackupTar.Reader tar = open(archive)) {
            BackupTar.Entry first = tar.next();
            if (first == null || !first.name().equals(BackupManifest.ENTRY)) throw new BaobabValidationException(archive + " is not a Baobab backup.");
            return BackupManifest.parse(new String(first.stream().readNBytes(1 << 20), StandardCharsets.UTF_8), archive.getFileName().toString());
        } catch (IOException | UncheckedIOException unreadable) {
            throw new BaobabValidationException(archive + " is not a Baobab backup, or is damaged: " + unreadable.getMessage());
        }
    }

    /** What {@link #extract} unpacked. */
    public record Extracted(BackupManifest manifest, Path database, Map<String, String> keys, long files) {
    }

    /**
     * Unpacks {@code archive} into {@code work}: the database dump into {@code work/database}, and the uploaded files
     * into {@code filesTarget}, keeping their modification times. Older archives it needs are found beside it.
     * {@code opener} opens an encrypted backup; null when it is plain.
     */
    public static Extracted extract(Path archive, Path work, Path filesTarget, BackupCipher.Opener opener) {
        BackupManifest manifest = manifest(archive);
        if (manifest.encrypted() && opener == null) throw new BaobabValidationException(archive.getFileName() + " is encrypted: give its passphrase.");
        Path folder = archive.toAbsolutePath().getParent();
        for (String needed : manifest.needs()) {
            if (!Files.isRegularFile(folder.resolve(needed + BackupManifest.ARCHIVE))) {
                throw new BaobabValidationException(archive.getFileName() + " keeps some uploaded files in earlier backups: put "
                        + String.join(", ", manifest.needs().stream().map(name -> name + BackupManifest.ARCHIVE).toList())
                        + " in the same folder. " + needed + BackupManifest.ARCHIVE + " is missing.");
            }
        }
        try {
            Files.createDirectories(work);
            Path database = work.resolve("database");
            Path index = work.resolve(BackupIndex.ENTRY);
            Map<String, String> keys = new LinkedHashMap<>();
            long files = 0;
            try (BackupTar.Reader tar = open(archive)) {
                for (BackupTar.Entry entry = tar.next(); entry != null; entry = tar.next()) {
                    String name = entry.name();
                    boolean sealed = name.endsWith(SEALED);
                    String plain = sealed ? name.substring(0, name.length() - SEALED.length()) : name;
                    if (plain.equals(BackupIndex.ENTRY)) {
                        write(entry, sealed, index, opener, archive);
                    } else if (plain.startsWith("keys/") && plain.endsWith(".key")) {
                        Path key = work.resolve("key-" + keys.size());
                        write(entry, sealed, key, opener, archive);
                        keys.put(plain.substring("keys/".length(), plain.length() - 4), Files.readString(key, StandardCharsets.US_ASCII).strip());
                        Files.delete(key);
                    } else if (plain.startsWith("database/")) {
                        write(entry, sealed, safe(database, plain.substring("database/".length())), opener, archive);
                    } else if (plain.startsWith("files/") && manifest.filesIncluded()) {
                        break;
                    }
                }
            }
            if (manifest.filesIncluded()) {
                if (!Files.exists(index)) throw new BaobabValidationException(archive.getFileName() + " has no file index.");
                Files.createDirectories(filesTarget);
                files += filesFrom(archive, manifest.name(), index, filesTarget, opener);
                for (String needed : manifest.needs()) files += filesFrom(folder.resolve(needed + BackupManifest.ARCHIVE), needed, index, filesTarget, opener);
                if (files != manifest.filesTotal()) {
                    throw new BaobabValidationException("The backup lists " + manifest.filesTotal() + " uploaded files but " + files
                            + " were found in it and the backups it needs; one of them is damaged or not the one it was made with.");
                }
            }
            return new Extracted(manifest, database, keys, files);
        } catch (IOException error) {
            throw new UncheckedIOException(error);
        }
    }

    /** Unpacks the files {@code holder} holds according to {@code index}; both are in path order. */
    private static long filesFrom(Path archive, String holder, Path index, Path target, BackupCipher.Opener opener) throws IOException {
        long found = 0;
        try (BackupTar.Reader tar = open(archive); BackupIndex.Reader lines = new BackupIndex.Reader(Files.newInputStream(index))) {
            BackupIndex.Line wanted = nextHeld(lines, holder);
            for (BackupTar.Entry entry = tar.next(); entry != null && wanted != null; entry = tar.next()) {
                String name = entry.name();
                if (!name.startsWith("files/")) continue;
                boolean sealed = name.endsWith(SEALED);
                // A plain archive names each file; an encrypted one holds them in index order under numbers only.
                String path = sealed ? wanted.path() : name.substring("files/".length());
                if (wanted.path().compareTo(path) < 0) {
                    throw new BaobabValidationException(archive.getFileName() + " is missing the uploaded file " + wanted.path() + ".");
                }
                if (!wanted.path().equals(path)) continue;
                Path file = safe(target, path);
                write(entry, sealed, file, opener, archive);
                Files.setLastModifiedTime(file, FileTime.fromMillis(wanted.modifiedMillis()));
                found++;
                wanted = nextHeld(lines, holder);
            }
        }
        return found;
    }

    private static BackupIndex.Line nextHeld(BackupIndex.Reader lines, String holder) {
        for (BackupIndex.Line line = lines.take(); line != null; line = lines.take()) if (line.holder().equals(holder)) return line;
        return null;
    }

    private static void write(BackupTar.Entry entry, boolean sealed, Path file, BackupCipher.Opener opener, Path archive) throws IOException {
        Files.createDirectories(file.getParent());
        try (OutputStream out = Files.newOutputStream(file)) {
            if (sealed) {
                if (opener == null) throw new BaobabValidationException(archive.getFileName() + " is encrypted: give its passphrase.");
                BackupCipher.decrypt(entry.stream(), out, opener, archive.toString());
            } else {
                entry.stream().transferTo(out);
            }
        }
    }

    /** {@code relative} inside {@code root}: an entry that tries to leave it is refused. */
    private static Path safe(Path root, String relative) {
        Path resolved = root.resolve(relative).normalize();
        if (!resolved.startsWith(root.normalize()) || relative.startsWith("/") || relative.contains("\\")) {
            throw new BaobabValidationException("The backup has an entry outside its folders: " + relative);
        }
        return resolved;
    }

    private static BackupTar.Reader open(Path archive) throws IOException {
        return new BackupTar.Reader(new ZstdInputStream(new BufferedInputStream(Files.newInputStream(archive), 1 << 16)));
    }

    /** The plain entries' names, for tests and checks. */
    public static List<String> names(Path archive) throws IOException {
        List<String> names = new ArrayList<>();
        try (BackupTar.Reader tar = open(archive)) {
            for (BackupTar.Entry entry = tar.next(); entry != null; entry = tar.next()) names.add(entry.name());
        }
        return names;
    }

    public static InputStream stream(Path archive) throws IOException {
        return new ZstdInputStream(new BufferedInputStream(Files.newInputStream(archive), 1 << 16));
    }
}
