package com.baobab.cli;

import com.baobab.cli.support.Terminal;
import com.baobab.core.exception.BaobabConfigurationException;
import com.baobab.core.exception.BaobabValidationException;
import com.baobab.core.module.BaobabAppDependencies;
import java.io.OutputStream;
import picocli.CommandLine.Command;
import picocli.CommandLine.Option;
import picocli.CommandLine.Parameters;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.concurrent.Callable;
import java.util.stream.Stream;

/**
 * Moves a server folder to a newer runtime download. With the server stopped, it backs up, unpacks the new runtime
 * beside the folder, carries the data, settings and installed apps across, and swaps the two folders, keeping the old
 * one beside it. Starting the server stays with its service manager.
 */
@Command(name = "upgrade", description = {"Move this server folder to a newer Baobab runtime download, with the server stopped.",
        "Backs up first, carries the data, settings and apps across, and keeps the old folder beside it."})
final class UpgradeCommand implements Callable<Integer> {

    @Parameters(paramLabel = "RUNTIME_ZIP", description = "The newer baobab-runtime-<version>.zip, with its .sha256 beside it if you have it.")
    Path zip;

    @Option(names = {"-y", "--yes"}, description = "Do not ask for confirmation.")
    boolean yes;

    @Option(names = "--no-backup", description = "Skip the backup taken first: only when the database has its own backup taken just now, such as a snapshot or point-in-time recovery.")
    boolean noBackup;

    @Override
    public Integer call() {
        Workspace server = Workspace.current();
        if (!server.isServer()) {
            throw new BaobabValidationException("`baobab upgrade` moves a server folder to a newer runtime. In a project, change the version in "
                    + Project.FILE + " and run baobab up; in a clone, pull.");
        }
        return server.exclusively(() -> {
            try {
                return upgrade(server, zip.toAbsolutePath().normalize(), yes, noBackup);
            } catch (IOException error) {
                throw new UncheckedIOException(error);
            }
        });
    }

    static int upgrade(Workspace server, Path zip, boolean yes) throws IOException {
        return upgrade(server, zip, yes, false);
    }

    static int upgrade(Workspace server, Path zip, boolean yes, boolean noBackup) throws IOException {
        if (!Files.isRegularFile(zip)) throw new BaobabValidationException("There is no file " + zip + ".");
        verify(zip);
        if (LocalServer.serving(server)) {
            throw new BaobabValidationException("Stop the server first, with its service manager or Ctrl+C, so nothing writes during the upgrade.");
        }
        Path root = server.root();
        String current = server.frameworkVersion();
        Path fresh = root.resolveSibling(root.getFileName() + ".upgrade");
        if (Files.exists(fresh)) AppSources.delete(fresh);
        Files.createDirectories(fresh);
        try {
            Project.unzip(zip, fresh);
            if (!Workspace.isServerFolder(fresh)) throw new BaobabValidationException(zip.getFileName() + " is not a Baobab runtime download.");
            String next = RuntimeLayout.version(fresh.resolve("baobab-server/server.jar"));
            if (BaobabAppDependencies.compareVersions(next, current) < 0) {
                throw new BaobabValidationException(zip.getFileName() + " holds Baobab " + next + ", older than this server's " + current
                        + ". To go back to an older version, start its kept folder and restore the backup made before the upgrade.");
            }
            Terminal.say("Upgrading this server from Baobab " + current + " to " + next + ".");
            AppPackage.describeVersions(server, next);
            if (!yes && !Terminal.confirm("Back up and upgrade " + root + "?", true, "--yes")) {
                Terminal.say("Nothing was changed.");
                return 1;
            }
            Database database = Database.of(server);
            if (noBackup) {
                Terminal.warn("No backup was taken first (--no-backup). To go back, restore the database's own backup and start the kept folder.");
            } else if (database.isH2() && !Files.isDirectory(server.dataDir().resolve("local-db"))) {
                Terminal.say("The server has no database yet, so there is nothing to back up.");
            } else {
                Terminal.ok("Backed up to " + Backups.create(server, database, null, true));
            }
            carryAcross(root, fresh);
        } catch (RuntimeException | IOException failed) {
            AppSources.delete(fresh);
            throw failed;
        }
        // Nothing of the old folder has changed until here; the swap keeps the folder's path, so services need no change.
        Path kept = root.resolveSibling(root.getFileName() + "-" + current);
        if (Files.exists(kept)) kept = root.resolveSibling(root.getFileName() + "-" + current + "-" + System.currentTimeMillis());
        try {
            Files.move(root, kept);
        } catch (IOException locked) {
            Terminal.warn("Could not rename " + root + " (" + locked.getMessage() + "). The upgraded server is ready in " + fresh
                    + ": move its .baobab back if you keep the old one, or start the new folder.");
            moveData(root, fresh);
            return 1;
        }
        moveData(kept, fresh);
        Files.move(fresh, root);
        Terminal.ok("Upgraded to Baobab " + RuntimeLayout.version(root.resolve("baobab-server/server.jar")) + ". Start the server: "
                + root.resolve("bin/baobab-server") + ", or your service.");
        Terminal.say("The old folder is kept as " + kept + ". To go back, stop the server, move .baobab into the old folder, give it its "
                + "old name, and restore the backup with baobab restore.");
        return 0;
    }

    /** Checks the download against the .sha256 beside it, when there is one. */
    private static void verify(Path zip) throws IOException {
        Path checksum = zip.resolveSibling(zip.getFileName() + ".sha256");
        if (!Files.isRegularFile(checksum)) {
            Terminal.say("No " + checksum.getFileName() + " beside it, so its checksum is not checked.");
            return;
        }
        try (InputStream in = new DigestInputStream(Files.newInputStream(zip), MessageDigest.getInstance("SHA-256"))) {
            in.transferTo(OutputStream.nullOutputStream());
            String actual = HexFormat.of().formatHex(((DigestInputStream) in).getMessageDigest().digest());
            String expected = Files.readString(checksum).strip().split("\\s+")[0];
            if (!actual.equalsIgnoreCase(expected)) throw new BaobabConfigurationException(zip.getFileName() + " does not match its checksum. Download it again.");
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    /** Copies the installed apps and the operator's settings into the new runtime, and points its start arguments at the apps. */
    private static void carryAcross(Path from, Path to) throws IOException {
        Path apps = from.resolve("baobab-apps");
        if (Files.isDirectory(apps)) RuntimeLayout.copyTree(apps, to.resolve("baobab-apps"));
        Path settings = from.resolve("config/baobab.properties");
        if (Files.isRegularFile(settings)) {
            // The new default stays beside the operator's, to compare.
            Files.move(to.resolve("config/baobab.properties"), to.resolve("config/baobab.properties.new"), StandardCopyOption.REPLACE_EXISTING);
            Files.copy(settings, to.resolve("config/baobab.properties"));
        }
        Path state = from.resolve(".baobab/installed-apps.json");
        if (Files.isRegularFile(state)) {
            Files.createDirectories(to.resolve(".baobab"));
            Files.copy(state, to.resolve(".baobab/installed-apps.json"), StandardCopyOption.REPLACE_EXISTING);
        }
        RuntimeLayout.writeArguments(new Workspace(to, to));
    }

    /** Moves the data folder (database files, uploads, keys, logs, backups) into the new runtime. */
    private static void moveData(Path from, Path to) throws IOException {
        Path data = from.resolve(".baobab");
        if (!Files.isDirectory(data)) return;
        Path target = to.resolve(".baobab");
        if (Files.isDirectory(target)) {
            try (Stream<Path> files = Files.list(target)) {
                for (Path file : files.toList()) {
                    if (!Files.exists(data.resolve(file.getFileName()))) Files.move(file, data.resolve(file.getFileName()));
                }
            }
            AppSources.delete(target);
        }
        Files.move(data, target);
    }
}
