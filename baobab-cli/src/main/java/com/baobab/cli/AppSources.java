package com.baobab.cli;

import com.baobab.cli.support.Shell;
import com.baobab.cli.support.Terminal;
import com.baobab.core.exception.BaobabConfigurationException;
import com.baobab.core.exception.BaobabValidationException;
import com.baobab.core.module.BaobabAppManifest;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.BasicFileAttributes;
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

    private AppSources() {
    }

    /** The app's folder in {@code baobab-apps}, ready to be recorded as installed. */
    static Path fetch(Workspace workspace, String source, String branch) {
        if (GIT.matcher(source).matches()) return cloned(workspace, source, branch);
        Path path = Path.of(source).toAbsolutePath().normalize();
        if (Files.isRegularFile(path) && path.toString().toLowerCase().endsWith(".zip")) return unzipped(workspace, path);
        if (Files.isDirectory(path)) return copied(workspace, path);
        // An app already in baobab-apps, installed again after an uninstall.
        Path module = Apps.find(workspace, source).getKey();
        accept(workspace, module, module);
        return module;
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
