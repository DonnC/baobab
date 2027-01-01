package com.baobab.cli;

import com.baobab.core.exception.BaobabValidationException;
import com.baobab.core.security.BaobabSecretKeys;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.PosixFilePermission;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.Arrays;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

/**
 * The site's key folder as backups see it. The server owns the keys: {@code .baobab/keys/site.key} encrypts new
 * Secret values, every other {@code *.key} there is an earlier key that still opens what it encrypted, and
 * {@code BAOBAB_SECRET_KEY}, when set, is the current key instead. No key is ever deleted.
 */
final class SiteKeys {

    static final String ENVIRONMENT_VARIABLE = "BAOBAB_SECRET_KEY";
    private static final String CURRENT = "site.key";

    private final Path folder;
    private final String inline;

    SiteKeys(Workspace workspace) {
        this.folder = workspace.dataDir().resolve("keys");
        String value = System.getenv(ENVIRONMENT_VARIABLE);
        this.inline = value == null || value.isBlank() ? null : value.strip();
        if (inline != null) id(inline);
    }

    /** Matches the server: the first 16 hex digits of SHA-256 over the raw key. */
    static String id(String material) {
        byte[] raw;
        try {
            raw = Base64.getDecoder().decode(material);
        } catch (IllegalArgumentException notBase64) {
            raw = new byte[0];
        }
        if (raw.length != 32) throw new BaobabValidationException("A site key must be base64 of 32 bytes.");
        return BaobabSecretKeys.Key.fingerprint(raw);
    }

    /** Every key in the folder, by id; the current one first. */
    Map<String, String> keyring() {
        Map<String, String> keys = new LinkedHashMap<>();
        if (!Files.isDirectory(folder)) return keys;
        try (Stream<Path> files = Files.list(folder)) {
            files.filter(file -> file.toString().endsWith(".key"))
                    .sorted((a, b) -> a.endsWith(CURRENT) ? -1 : b.endsWith(CURRENT) ? 1 : a.compareTo(b))
                    .forEach(file -> {
                        String material = read(file);
                        keys.putIfAbsent(id(material), material);
                    });
        } catch (IOException error) {
            throw new UncheckedIOException(error);
        }
        return keys;
    }

    /** The key new values are encrypted with, or null before the server first started. */
    String currentId() {
        if (inline != null) return id(inline);
        Path site = folder.resolve(CURRENT);
        return Files.isRegularFile(site) ? id(read(site)) : null;
    }

    /** Refuses, before anything changes, data whose Secret values this site could not read after {@link #install}. */
    void check(Map<String, String> carried, String needed) {
        carried.forEach((wanted, material) -> {
            if (!id(material).equals(wanted)) throw new BaobabValidationException("Key " + wanted + " in the backup does not match its contents.");
        });
        if (needed == null) return;
        if (inline != null && !id(inline).equals(needed)) {
            throw new BaobabValidationException(ENVIRONMENT_VARIABLE + " holds key " + id(inline) + ", but this data was written with key "
                    + needed + ". Set " + ENVIRONMENT_VARIABLE + " to that key; nothing was changed.");
        }
        if (inline == null && !carried.containsKey(needed) && !keyring().containsKey(needed)) {
            throw new BaobabValidationException("This data was written with site key " + needed + ", which neither the backup nor this site holds. Set "
                    + ENVIRONMENT_VARIABLE + " to it; nothing was changed.");
        }
    }

    /** Adds the carried keys and makes {@code needed} the key for new values; a replaced site.key stays under its id. */
    void install(Map<String, String> carried, String needed) {
        check(carried, needed);
        try {
            Files.createDirectories(folder);
            ownerOnly(folder, "rwx------");
            Map<String, String> present = keyring();
            for (Map.Entry<String, String> key : carried.entrySet()) {
                if (!present.containsKey(key.getKey())) write(folder.resolve(key.getKey() + ".key"), key.getValue());
            }
            if (inline != null || needed == null) return;
            Path site = folder.resolve(CURRENT);
            if (Files.isRegularFile(site)) {
                String existing = id(read(site));
                if (existing.equals(needed)) return;
                Path retired = folder.resolve(existing + ".key");
                if (Files.exists(retired)) Files.delete(site);
                else Files.move(site, retired);
            }
            Files.move(folder.resolve(needed + ".key"), site, StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException error) {
            throw new UncheckedIOException(error);
        }
    }

    /** The folder as it is now; running the result puts it back, for a restore that did not finish. */
    Runnable remember() {
        Map<String, byte[]> before = new LinkedHashMap<>();
        try {
            if (Files.isDirectory(folder)) {
                try (Stream<Path> files = Files.list(folder)) {
                    for (Path file : files.filter(f -> f.toString().endsWith(".key")).toList()) before.put(file.getFileName().toString(), Files.readAllBytes(file));
                }
            }
        } catch (IOException error) {
            throw new UncheckedIOException(error);
        }
        return () -> {
            try {
                if (Files.isDirectory(folder)) {
                    try (Stream<Path> files = Files.list(folder)) {
                        for (Path file : files.filter(f -> f.toString().endsWith(".key")).toList()) {
                            byte[] old = before.get(file.getFileName().toString());
                            if (old == null || !Arrays.equals(old, Files.readAllBytes(file))) Files.delete(file);
                        }
                    }
                }
                for (Map.Entry<String, byte[]> file : before.entrySet()) {
                    if (!Files.exists(folder.resolve(file.getKey()))) write(folder.resolve(file.getKey()), new String(file.getValue(), StandardCharsets.US_ASCII).strip());
                }
            } catch (IOException error) {
                throw new UncheckedIOException(error);
            }
        };
    }

    private static String read(Path file) {
        try {
            if (supportsPosix(file) && Files.getPosixFilePermissions(file).stream().anyMatch(p -> !p.name().startsWith("OWNER"))) {
                throw new BaobabValidationException(file + " must be readable by its owner only. Run: chmod 600 " + file);
            }
            String material = Files.readString(file, StandardCharsets.US_ASCII).strip();
            id(material);
            return material;
        } catch (IOException error) {
            throw new UncheckedIOException(error);
        }
    }

    private static void write(Path file, String material) throws IOException {
        Files.writeString(file, material + "\n", StandardCharsets.US_ASCII, StandardOpenOption.CREATE_NEW);
        ownerOnly(file, "rw-------");
    }

    private static void ownerOnly(Path path, String permissions) throws IOException {
        if (supportsPosix(path)) {
            Set<PosixFilePermission> owner = PosixFilePermissions.fromString(permissions);
            Files.setPosixFilePermissions(path, owner);
        }
    }

    private static boolean supportsPosix(Path path) {
        return path.getFileSystem().supportedFileAttributeViews().contains("posix");
    }
}
