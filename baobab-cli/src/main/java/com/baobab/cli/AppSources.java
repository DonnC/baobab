package com.baobab.cli;

import com.baobab.cli.support.Shell;
import com.baobab.cli.support.Terminal;
import com.baobab.core.exception.BaobabConfigurationException;
import com.baobab.core.exception.BaobabValidationException;
import com.baobab.core.module.BaobabAppManifest;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/** Brings an app into {@code baobab-apps}: from git, a folder or a zip, after checking it fits. */
final class AppSources {

    private static final Pattern GIT = Pattern.compile("^(https?|ssh|git|file)://.*|^[\\w.-]+@[\\w.-]+:.*|.*\\.git$");

    private static final long MAX_DOWNLOAD = 500L * 1024 * 1024;

    private AppSources() {
    }

    /** The app's folder in {@code baobab-apps}, ready to be recorded as installed. */
    static Path fetch(Workspace workspace, String source, String branch) {
        if (GIT.matcher(source).matches()) return cloned(workspace, source, branch);
        Path path = Path.of(source).toAbsolutePath().normalize();
        if (Files.isRegularFile(path) && path.toString().toLowerCase().endsWith(".zip")) return unzipped(workspace, path);
        if (Files.isDirectory(path)) return copied(workspace, path);
        // An app already in baobab-apps, installed again after an uninstall.
        var named = AppCatalog.named(source);
        boolean present = Apps.present(workspace).values().stream()
                .anyMatch(app -> source.equals(app.appId()) || source.equals(app.artifactId()));
        if (named.isPresent() && !present) return fromCatalog(workspace, named.get()[0], named.get()[1], null);
        Path module = Apps.find(workspace, source).getKey();
        accept(workspace, module, module);
        return module;
    }

    /** Installs {@code name}, at {@code version} or its latest, from the catalog at {@code catalogLocation} (or the default). */
    static Path fromCatalog(Workspace workspace, String name, String version, String catalogLocation) {
        String location = AppCatalog.location(catalogLocation);
        AppCatalog.Release release = AppCatalog.load(location).find(name, version);
        Terminal.say("Installing " + name + " " + release.version() + " from the catalog at " + location + " ...");
        if (release.git() != null && !release.git().isBlank()) {
            return release.path() == null || release.path().isBlank()
                    ? cloned(workspace, release.git(), release.tag())
                    : clonedFolder(workspace, release.git(), release.tag(), release.path());
        }
        if (release.zip() != null && !release.zip().isBlank()) {
            Path zip = downloaded(workspace, release);
            try {
                return unzipped(workspace, zip);
            } finally {
                delete(zip);
            }
        }
        throw new BaobabValidationException(name + " " + release.version() + " has neither a git repository nor a zip in the catalog.");
    }

    /** Clones a repository holding several apps and takes the one in {@code folder}. */
    private static Path clonedFolder(Workspace workspace, String url, String tag, String folder) {
        Shell.require("git", "Install git to install apps from a repository.");
        Path staging = workspace.dataDir().resolve("staging/clone-" + UUID.randomUUID().toString().substring(0, 8));
        Path log = workspace.log("app-install");
        List<String> command = new ArrayList<>(List.of("git", "clone", "--quiet", "--depth", "1"));
        if (tag != null && !tag.isBlank()) command.addAll(List.of("--branch", tag));
        command.addAll(List.of(url, staging.toString()));
        try {
            mkdirs(staging.getParent());
            if (Shell.run(command, workspace.root(), log) != 0) throw new BaobabConfigurationException("git could not clone " + url + ". See " + log);
            Path app = staging.resolve(folder).normalize();
            if (!app.startsWith(staging) || !Files.isRegularFile(Apps.manifestPath(app))) {
                throw new BaobabValidationException("There is no app in " + folder + " of " + url + ".");
            }
            Path target = accept(workspace, app, null);
            copyTree(app, target);
            return target;
        } finally {
            delete(staging);
        }
    }

    /** Downloads a catalog zip, at most 500 MB, and refuses it unless its SHA-256 matches the catalog. */
    private static Path downloaded(Workspace workspace, AppCatalog.Release release) {
        if (release.sha256() == null || !release.sha256().matches("(?i)[0-9a-f]{64}")) {
            throw new BaobabValidationException("The catalog gives no SHA-256 for " + release.zip() + ", so it can't be checked.");
        }
        Path file = workspace.dataDir().resolve("staging/download-" + UUID.randomUUID().toString().substring(0, 8) + ".zip");
        try {
            mkdirs(file.getParent());
            var client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10))
                    .followRedirects(HttpClient.Redirect.NORMAL).build();
            var response = client.send(HttpRequest.newBuilder(URI.create(release.zip())).GET().build(),
                    HttpResponse.BodyHandlers.ofInputStream());
            if (response.statusCode() != 200) throw new BaobabConfigurationException(release.zip() + " answered " + response.statusCode() + ".");
            var digest = MessageDigest.getInstance("SHA-256");
            long size = 0;
            try (InputStream in = response.body(); var out = Files.newOutputStream(file)) {
                byte[] buffer = new byte[64 * 1024];
                for (int read = in.read(buffer); read >= 0; read = in.read(buffer)) {
                    size += read;
                    if (size > MAX_DOWNLOAD) throw new BaobabValidationException(release.zip() + " is over 500 MB.");
                    digest.update(buffer, 0, read);
                    out.write(buffer, 0, read);
                }
            }
            String actual = HexFormat.of().formatHex(digest.digest());
            if (!actual.equalsIgnoreCase(release.sha256())) {
                throw new BaobabValidationException(release.zip() + " does not match the catalog's SHA-256, so it was not installed.");
            }
            return file;
        } catch (IOException | NoSuchAlgorithmException error) {
            throw new BaobabConfigurationException("Could not download " + release.zip() + ": " + error.getMessage(), error);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new BaobabConfigurationException("Downloading " + release.zip() + " was interrupted.", interrupted);
        }
    }

    private static Path cloned(Workspace workspace, String url, String branch) {
        Shell.require("git", "Install git to install apps from a repository.");
        Path staging = workspace.apps().resolve(".clone-" + UUID.randomUUID().toString().substring(0, 8));
        Path log = workspace.log("app-install");
        Terminal.say("Cloning " + url + " ...");
        List<String> command = branch == null ? List.of("git", "clone", "--quiet", url, staging.toString())
                : List.of("git", "clone", "--quiet", "--branch", branch, url, staging.toString());
        try {
            mkdirs(workspace.apps());
            if (Shell.run(command, workspace.apps(), log) != 0) {
                throw new BaobabConfigurationException("git could not clone " + url + ". See " + log);
            }
            return moveIn(workspace, staging);
        } finally {
            delete(staging);
        }
    }

    private static Path unzipped(Workspace workspace, Path zip) {
        Path staging = workspace.dataDir().resolve("staging/app-" + UUID.randomUUID().toString().substring(0, 8));
        try {
            extract(zip, staging);
            try (Stream<Path> found = Files.find(staging, 5, (file, attributes) -> file.endsWith("src/main/resources/baobab-app.json"))) {
                List<Path> manifests = found.toList();
                if (manifests.size() != 1) throw new BaobabValidationException(zip + " must hold exactly one app, with one baobab-app.json.");
                return moveIn(workspace, manifests.getFirst().getParent().getParent().getParent().getParent());
            }
        } catch (IOException error) {
            throw new UncheckedIOException(error);
        } finally {
            delete(staging);
        }
    }

    private static Path copied(Workspace workspace, Path folder) {
        if (!Files.isRegularFile(Apps.manifestPath(folder))) {
            throw new BaobabValidationException("There is no app in " + folder + ": it has no src/main/resources/baobab-app.json.");
        }
        if (folder.getParent() != null && folder.getParent().equals(workspace.apps().toAbsolutePath().normalize())) {
            accept(workspace, folder, folder);
            return folder;
        }
        Path target = accept(workspace, folder, null);
        copyTree(folder, target);
        return target;
    }

    /** Moves a fetched app to its place in {@code baobab-apps}. */
    private static Path moveIn(Workspace workspace, Path staged) {
        Path target = accept(workspace, staged, null);
        try {
            Files.move(staged, target, StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException notSameDisk) {
            copyTree(staged, target);
        }
        return target;
    }

    /** Checks the app's manifest and the apps it needs; returns where it goes. */
    private static Path accept(Workspace workspace, Path module, Path inPlace) {
        BaobabAppManifest app = Apps.read(module);
        Path target = workspace.apps().resolve(app.artifactId());
        if (inPlace == null && Files.exists(target)) {
            throw new BaobabValidationException(app.appLabel() + " is already in " + target + ". To update it, pull in that folder with git.");
        }
        for (Map.Entry<Path, BaobabAppManifest> other : Apps.present(workspace).entrySet()) {
            if (other.getValue().appId().equals(app.appId()) && !other.getKey().equals(inPlace)) {
                throw new BaobabValidationException("Another app in " + other.getKey() + " already uses the id " + app.appId() + ".");
            }
        }
        Apps.requireDependencies(Apps.with(Apps.enabled(workspace), app), "Install the apps it needs first.");
        return target;
    }

    /** Unpacks a zip, refusing entries that would land outside {@code target}. */
    static void extract(Path zip, Path target) throws IOException {
        mkdirs(target);
        try (InputStream in = Files.newInputStream(zip); ZipInputStream archive = new ZipInputStream(in)) {
            for (ZipEntry entry = archive.getNextEntry(); entry != null; entry = archive.getNextEntry()) {
                Path file = target.resolve(entry.getName()).normalize();
                if (!file.startsWith(target)) throw new BaobabValidationException(zip + " has an entry outside its folder: " + entry.getName());
                if (entry.isDirectory()) {
                    Files.createDirectories(file);
                } else {
                    Files.createDirectories(file.getParent());
                    Files.copy(archive, file, StandardCopyOption.REPLACE_EXISTING);
                }
            }
        }
    }

    static void copyTree(Path from, Path to) {
        try (Stream<Path> files = Files.walk(from)) {
            for (Path file : files.toList()) {
                Path target = to.resolve(from.relativize(file).toString());
                if (Files.isDirectory(file)) Files.createDirectories(target);
                else Files.copy(file, target, StandardCopyOption.COPY_ATTRIBUTES);
            }
        } catch (IOException error) {
            throw new UncheckedIOException(error);
        }
    }

    static void delete(Path folder) {
        if (!Files.exists(folder)) return;
        try {
            Files.walkFileTree(folder, new SimpleFileVisitor<>() {
                @Override
                public FileVisitResult visitFile(Path file, BasicFileAttributes attributes) throws IOException {
                    file.toFile().setWritable(true); // git keeps its objects read-only.
                    Files.delete(file);
                    return FileVisitResult.CONTINUE;
                }

                @Override
                public FileVisitResult postVisitDirectory(Path dir, IOException failure) throws IOException {
                    Files.delete(dir);
                    return FileVisitResult.CONTINUE;
                }
            });
        } catch (IOException error) {
            throw new UncheckedIOException(error);
        }
    }

    private static void mkdirs(Path folder) {
        try {
            Files.createDirectories(folder);
        } catch (IOException error) {
            throw new UncheckedIOException(error);
        }
    }
}
