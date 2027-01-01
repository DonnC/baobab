package com.baobab.server.secrets;

import com.baobab.core.exception.BaobabConfigurationException;
import com.baobab.core.security.BaobabSecretKeys;
import com.baobab.core.siteevent.BaobabOnSiteEvent;
import com.baobab.core.siteevent.BaobabSiteEvents;
import com.baobab.core.siteevent.SiteEvent;
import com.baobab.server.config.BaobabWorkspaceLocator;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.FileTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Objects;
import org.springframework.beans.factory.annotation.Autowired;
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
import java.util.List;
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
    /** Keys no stored value uses any more; kept for old backups, never loaded. */
    static final String RETIRED_FOLDER = "retired";
    /** How often a server looks whether another one rotated the key in the shared folder. */
    static final long RELOAD_MILLIS = 30_000;
    /** Site event sent after this server rotates the key: carries nothing; the key never leaves the key folder. */
    public static final String TOPIC = "baobab.site-key-rotated";
    private volatile BaobabSiteEvents siteEvents;
    private static final SecureRandom RANDOM = new SecureRandom();

    private final Path directory;
    private final Optional<Key> inline;
    private volatile Optional<Key> current;
    private volatile Map<String, Key> all = Map.of();
    private volatile long checkedAt;
    private volatile FileTime currentChanged;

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
        reloadIfRotated();
        return current;
    }

    @Override
    public Optional<Key> find(String id) {
        Key key = all.get(id);
        if (key == null && inline.isEmpty()) {
            // Another server may have rotated since this one last looked.
            load();
            key = all.get(id);
        }
        return Optional.ofNullable(key);
    }

    @Override
    public boolean rotatable() {
        return inline.isEmpty();
    }

    @Override
    public Set<String> ids() {
        return all.keySet();
    }

    /**
     * Writes a new {@code site.key}; the old one becomes {@code <id>.key} beside it and still opens what it encrypted.
     * Each step is a rename, so a crash leaves either the old or the new current key, never none.
     */
    @Override
    public synchronized Key rotate() {
        if (inline.isPresent()) return BaobabSecretKeys.super.rotate();
        Key previous = current.orElseThrow(() -> new BaobabConfigurationException("The site has no key yet; start the server once first."));
        byte[] material = new byte[32];
        RANDOM.nextBytes(material);
        try {
            Path fresh = directory.resolve(CURRENT_FILE + ".new");
            Files.deleteIfExists(fresh);
            createOwnerOnly(fresh);
            Files.writeString(fresh, Base64.getEncoder().encodeToString(material) + "\n", StandardCharsets.US_ASCII,
                    StandardOpenOption.TRUNCATE_EXISTING, StandardOpenOption.WRITE);
            Path old = directory.resolve(previous.id() + ".key");
            if (!Files.exists(old)) Files.copy(directory.resolve(CURRENT_FILE), old, StandardCopyOption.COPY_ATTRIBUTES);
            Files.move(fresh, directory.resolve(CURRENT_FILE), StandardCopyOption.REPLACE_EXISTING,
                    StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException failure) {
            throw new BaobabConfigurationException("Cannot write the new site key in " + directory, failure);
        }
        load();
        var events = siteEvents;
        if (events != null && events.sharedBetweenServers()) {
            try {
                events.publishSiteWide(TOPIC, Map.of());
            } catch (RuntimeException failure) {
                // The other servers still find the new key within RELOAD_MILLIS.
            }
        }
        return current.orElseThrow();
    }

    @Autowired(required = false)
    void siteEvents(BaobabSiteEvents siteEvents) {
        this.siteEvents = siteEvents;
    }

    /** Another server rotated the key in the shared folder: look at the folder on the next use, not within 30 seconds. */
    @BaobabOnSiteEvent(TOPIC)
    void rotatedElsewhere(SiteEvent event) {
        if (!event.fromHere()) checkedAt = 0;
    }

    /** Moves those keys' files to {@code retired/}, out of the folder servers load; running servers keep them until restarted. */
    @Override
    public synchronized List<String> retire(Collection<String> ids) {
        String now = current.map(Key::id).orElse("");
        List<String> retired = new ArrayList<>();
        Path folder = directory.resolve(RETIRED_FOLDER);
        try (Stream<Path> files = Files.list(directory)) {
            for (Path file : files.filter(path -> path.getFileName().toString().endsWith(".key")).toList()) {
                if (file.getFileName().toString().equals(CURRENT_FILE)) continue;
                Key key = Key.of(read(file));
                if (key.id().equals(now) || !ids.contains(key.id())) continue;
                Files.createDirectories(folder);
                ownerOnly(folder, "rwx------");
                Files.move(file, folder.resolve(key.id() + ".key"), StandardCopyOption.REPLACE_EXISTING);
                retired.add(key.id());
            }
        } catch (IOException failure) {
            throw new BaobabConfigurationException("Cannot retire keys in " + directory, failure);
        }
        return retired;
    }

    private void reloadIfRotated() {
        if (inline.isPresent()) return;
        long now = System.currentTimeMillis();
        if (now - checkedAt < RELOAD_MILLIS) return;
        checkedAt = now;
        try {
            Path file = directory.resolve(CURRENT_FILE);
            FileTime changed = Files.exists(file) ? Files.getLastModifiedTime(file) : null;
            if (!Objects.equals(changed, currentChanged)) load();
        } catch (IOException ignored) {
            // Keep the keys already loaded.
        }
    }

    private static void createOwnerOnly(Path file) throws IOException {
        if (Files.getFileStore(file.getParent()).supportsFileAttributeView("posix")) {
            Files.createFile(file, PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------")));
        } else {
            Files.createFile(file);
        }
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

    private synchronized void load() {
        // Keys already loaded stay for the life of this process, so a retired key still opens values it has cached.
        Map<String, Key> keys = new LinkedHashMap<>(all == null ? Map.of() : all);
        Optional<Key> fromFile = Optional.empty();
        if (Files.isDirectory(directory)) {
            try (Stream<Path> files = Files.list(directory)) {
                for (Path file : files.filter(path -> path.getFileName().toString().endsWith(".key")).sorted().toList()) {
                    Key key = Key.of(read(file));
                    keys.put(key.id(), key);
                    if (file.getFileName().toString().equals(CURRENT_FILE)) {
                        fromFile = Optional.of(key);
                        currentChanged = Files.getLastModifiedTime(file);
                    }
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
