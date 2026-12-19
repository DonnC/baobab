package com.baobab.server.secrets;

import com.baobab.core.exception.BaobabConfigurationException;
import com.baobab.core.security.BaobabSecretKeys;
import com.baobab.server.config.BaobabWorkspaceLocator;
import org.springframework.core.env.Environment;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.PosixFilePermission;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Stream;

/**
 * The default key source: the site's key folder, {@code .baobab/keys} ({@code baobab.security.secret-key-dir} to
 * move it). {@code site.key} encrypts new values; every other {@code *.key} file is an earlier key that still opens
 * what it encrypted. Baobab creates {@code site.key} on first start and backups carry the folder, so nobody has to
 * manage it. {@code BAOBAB_SECRET_KEY} (base64 of 32 bytes), when set, is the current key instead and is managed by
 * the deployment.
 */
public class SiteSecretKeys implements BaobabSecretKeys {
    public static final String ENVIRONMENT_VARIABLE = "BAOBAB_SECRET_KEY";
    public static final String DIRECTORY_PROPERTY = "baobab.security.secret-key-dir";
    static final String CURRENT_FILE = "site.key";
    private static final SecureRandom RANDOM = new SecureRandom();

    private final Path directory;
    private final Optional<Key> inline;
    private volatile Optional<Key> current;
    private volatile Map<String, Key> all;

    public SiteSecretKeys(Environment environment, BaobabWorkspaceLocator locator) {
        String configured = environment.getProperty(DIRECTORY_PROPERTY);
        this.directory = configured != null && !configured.isBlank() ? Path.of(configured)
                : locator.workspaceRoot().resolve(".baobab").resolve("keys");
        String value = environment.getProperty(ENVIRONMENT_VARIABLE);
        this.inline = value == null || value.isBlank() ? Optional.empty() : Optional.of(Key.of(decode(value.trim(), ENVIRONMENT_VARIABLE)));
        load();
    }

    @Override
    public Optional<Key> current() {
        return current;
    }

    @Override
    public Optional<Key> find(String id) {
        return Optional.ofNullable(all.get(id));
    }

    @Override
    public synchronized Optional<Key> provision() {
        if (current.isPresent()) return current;
        byte[] material = new byte[32];
        RANDOM.nextBytes(material);
        try {
            Files.createDirectories(directory);
            ownerOnly(directory, "rwx------");
            Path file = directory.resolve(CURRENT_FILE);
            if (Files.getFileStore(directory).supportsFileAttributeView("posix")) {
                Files.createFile(file, PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------")));
            } else {
                Files.createFile(file);
            }
            Files.writeString(file, Base64.getEncoder().encodeToString(material) + "\n", StandardCharsets.US_ASCII,
                    StandardOpenOption.TRUNCATE_EXISTING, StandardOpenOption.WRITE);
        } catch (FileAlreadyExistsException raced) {
            // Another process created it first; use that one.
        } catch (IOException failure) {
            throw new BaobabConfigurationException("Cannot create the site key in " + directory, failure);
        }
        load();
        return current;
    }

    @Override
    public String describe() {
        return inline.isPresent() ? ENVIRONMENT_VARIABLE : directory.toString();
    }

    private void load() {
        Map<String, Key> keys = new LinkedHashMap<>();
        Optional<Key> fromFile = Optional.empty();
        if (Files.isDirectory(directory)) {
            try (Stream<Path> files = Files.list(directory)) {
                for (Path file : files.filter(path -> path.getFileName().toString().endsWith(".key")).sorted().toList()) {
                    Key key = Key.of(read(file));
                    keys.put(key.id(), key);
                    if (file.getFileName().toString().equals(CURRENT_FILE)) fromFile = Optional.of(key);
                }
            } catch (IOException failure) {
                throw new BaobabConfigurationException("Cannot read the site keys in " + directory, failure);
            }
        }
        inline.ifPresent(key -> keys.put(key.id(), key));
        this.all = Map.copyOf(keys);
        this.current = inline.isPresent() ? inline : fromFile;
    }

    private static byte[] read(Path file) throws IOException {
        if (Files.getFileStore(file).supportsFileAttributeView("posix")) {
            Set<PosixFilePermission> permissions = Files.getPosixFilePermissions(file);
            if (permissions.stream().anyMatch(permission -> permission.name().startsWith("GROUP_") || permission.name().startsWith("OTHERS_"))) {
                throw new BaobabConfigurationException("The site key " + file + " must be readable by its owner only (chmod 600).");
            }
        }
        return decode(Files.readString(file, StandardCharsets.US_ASCII).trim(), file.toString());
    }

    private static void ownerOnly(Path path, String permissions) throws IOException {
        if (Files.getFileStore(path).supportsFileAttributeView("posix")) {
            Files.setPosixFilePermissions(path, PosixFilePermissions.fromString(permissions));
        }
    }

    private static byte[] decode(String value, String where) {
        try {
            byte[] material = Base64.getDecoder().decode(value);
            if (material.length != 32) throw new IllegalArgumentException();
            return material;
        } catch (IllegalArgumentException invalid) {
            throw new BaobabConfigurationException(where + " must hold a base64-encoded 32-byte key.");
        }
    }
}
