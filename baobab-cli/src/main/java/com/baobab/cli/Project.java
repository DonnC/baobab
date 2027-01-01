package com.baobab.cli;

import com.baobab.cli.support.Shell;
import com.baobab.cli.support.Terminal;
import com.baobab.core.exception.BaobabConfigurationException;
import com.baobab.core.exception.BaobabValidationException;
import com.baobab.core.utils.BaobabJsonUtils;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.OpenOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * A Baobab project: a folder of apps whose {@code baobab.json} pins a Baobab version. The server, Desk and the shared
 * web packages come from that version's runtime, downloaded once per computer into {@code ~/.baobab/runtimes}. The
 * command itself hands over to the pinned version's command, so a project always runs the version it pinned.
 */
final class Project {

    static final String FILE = "baobab.json";
    /** Set on the command a project hands over to, so it never hands over again. */
    private static final String HANDED_OVER = "BAOBAB_HANDED_OVER";
    private static final String RELEASES = "https://github.com/DonnC/baobab/releases/download";

    private Project() {
    }

    /** The Baobab version a project pins. */
    static String pin(Path root) {
        try {
            Object version = BaobabJsonUtils.toMap(Files.readString(root.resolve(FILE))).get("baobab");
            if (version instanceof String text && text.matches("\\d+\\.\\d+\\.\\d+([.-][\\w.]+)?")) return text;
        } catch (IOException error) {
            throw new UncheckedIOException(error);
        } catch (RuntimeException unreadable) {
            // Reported below.
        }
        throw new BaobabValidationException(root.resolve(FILE) + " must hold the Baobab version, such as {\"baobab\": \"0.2.0\"}.");
    }

    /** This command's version, or null when it was built from a clone. */
    static String ownVersion() {
        return BaobabCli.class.getPackage().getImplementationVersion();
    }

    /** The runtime this command belongs to, or null when it runs from a clone's build. */
    static Path ownHome() {
        try {
            Path jar = Path.of(BaobabCli.class.getProtectionDomain().getCodeSource().getLocation().toURI());
            Path home = jar.getParent() == null ? null : jar.getParent().getParent();
            return home != null && jar.getParent().getFileName().toString().equals("cli")
                    && Files.isRegularFile(home.resolve("baobab-server/server.jar")) ? home : null;
        } catch (URISyntaxException | RuntimeException unknown) {
            return null;
        }
    }

    /** The runtime of the version {@code root} pins: this command's own when it is that version, otherwise the cached download. */
    static Path runtimeFor(Path root) {
        String pinned = pin(root);
        Path own = ownHome();
        if (own != null && pinned.equals(ownVersion())) return own;
        return ensure(pinned);
    }

    /**
     * When the current folder is a project that pins another version, runs that version's command with the same
     * arguments and returns its exit code; otherwise null.
     */
    static Integer handOver(String[] args) {
        if (System.getenv(HANDED_OVER) != null) return null;
        Path root = projectRoot(Path.of(""));
        if (root == null) return null;
        String pinned = pin(root);
        if (pinned.equals(ownVersion()) && ownHome() != null) return null;
        Path home = ensure(pinned);
        if (!Files.isRegularFile(home.resolve("cli/baobab-cli.jar"))) {
            throw new BaobabConfigurationException("Baobab " + pinned + " predates projects and has no baobab command. Pin 0.3.0 or later in " + FILE + ".");
        }
        List<String> command = new ArrayList<>(List.of(home.resolve(Shell.isWindows() ? "bin/baobab.cmd" : "bin/baobab").toString()));
        command.addAll(List.of(args));
        try {
            ProcessBuilder builder = new ProcessBuilder(command).inheritIO();
            builder.environment().put(HANDED_OVER, pinned);
            return builder.start().waitFor();
        } catch (IOException error) {
            throw new UncheckedIOException(error);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return 130;
        }
    }

    /** The nearest project at or above {@code start}; a clone above it wins, as it does for every command. */
    private static Path projectRoot(Path start) {
        for (Path dir = start.toAbsolutePath().normalize(); dir != null; dir = dir.getParent()) {
            if (Workspace.isClone(dir)) return null;
            if (Files.isRegularFile(dir.resolve(FILE))) return dir;
        }
        return null;
    }

    /** The current clone or project; in a folder that is neither, offers to make it a project on this command's version. */
    static Workspace currentOrCreate() {
        Workspace found = Workspace.lookup(Path.of(""));
        if (found != null) return found;
        Path dir = Path.of("").toAbsolutePath().normalize();
        String version = ownVersion();
        Path home = ownHome();
        if (version == null || home == null) {
            throw new BaobabConfigurationException("Not inside a Baobab clone or project. Projects are made with the baobab command of a "
                    + "runtime download; see the docs page Run the runtime download.");
        }
        if (!Terminal.interactive()) {
            throw new BaobabConfigurationException("Not inside a Baobab clone or project. Run the command in a terminal to make "
                    + dir + " a project, or write " + FILE + " with {\"baobab\": \"" + version + "\"}.");
        }
        if (!Terminal.confirm("Make " + dir + " a Baobab " + version + " project?", true, "")) {
            throw new BaobabValidationException("Nothing was changed.");
        }
        create(dir, version, home);
        Terminal.ok("Made a Baobab " + version + " project: " + FILE + ", baobab-apps/ and the Maven wrapper.");
        return new Workspace(dir, home);
    }

    /** Writes the pin, the apps folder, the Maven wrapper that builds the apps, and a .gitignore for local data. */
    static void create(Path dir, String version, Path home) {
        try {
            Map<String, Object> pin = new LinkedHashMap<>();
            pin.put("baobab", version);
            Files.writeString(dir.resolve(FILE), BaobabJsonUtils.toPrettyJson(pin) + "\n");
            Files.createDirectories(dir.resolve("baobab-apps"));
            copyWrapper(dir, home);
            Path ignore = dir.resolve(".gitignore");
            String ignored = Files.isRegularFile(ignore) ? Files.readString(ignore) : "";
            if (!ignored.lines().anyMatch(line -> line.strip().equals(".baobab/"))) {
                Files.writeString(ignore, ignored + (ignored.isEmpty() || ignored.endsWith("\n") ? "" : "\n") + "# Local data, logs and state\n.baobab/\n");
            }
        } catch (IOException error) {
            throw new UncheckedIOException(error);
        }
    }

    /**
     * The pinned runtime's portal packages, copied into the project's .baobab/packages, so portals link to the same
     * path on every computer and after every pin change. Copied again when the pin changes.
     */
    static Path packages(Workspace workspace) {
        Path packages = workspace.dataDir().resolve("packages");
        Path marker = packages.resolve(".version");
        String version = pin(workspace.root());
        try {
            if (Files.isRegularFile(marker) && Files.readString(marker).strip().equals(version)) return packages;
            Path source = workspace.runtime().resolve("packages");
            if (!Files.isDirectory(source)) return packages;
            if (Files.exists(packages)) AppSources.delete(packages);
            try (var files = Files.walk(source)) {
                for (Path file : files.sorted().toList()) {
                    Path copy = packages.resolve(source.relativize(file).toString());
                    if (Files.isDirectory(file)) Files.createDirectories(copy);
                    else Files.copy(file, copy, StandardCopyOption.REPLACE_EXISTING);
                }
            }
            Files.writeString(marker, version + "\n");
            return packages;
        } catch (IOException error) {
            throw new UncheckedIOException(error);
        }
    }

    /** An app's reference to the framework: the parent and baobab-core, by version. */
    private static final Pattern FRAMEWORK_VERSION = Pattern.compile(
            "(<groupId>com\\.github\\.DonnC\\.baobab</groupId>\\s*<artifactId>baobab-(?:parent|core|test)</artifactId>\\s*<version>)([^<]+)(</version>)");

    /**
     * After the pin in baobab.json changes, moves the project's apps to that version. A backup is made first, with the
     * server stopped, so the move can be undone with baobab restore.
     */
    static void followPin(Workspace workspace) {
        String version = "v" + pin(workspace.root());
        Map<Path, String> moved = new LinkedHashMap<>();
        for (AppPom app : appPoms(workspace)) {
            String text = app.text();
            Matcher matcher = FRAMEWORK_VERSION.matcher(text);
            boolean differs = false;
            while (matcher.find()) differs |= !matcher.group(2).equals(version);
            if (differs) moved.put(app.pom(), FRAMEWORK_VERSION.matcher(text).replaceAll("$1" + version + "$3"));
        }
        if (moved.isEmpty()) return;
        Terminal.say("Moving " + moved.size() + " app(s) to Baobab " + version.substring(1) + ".");
        LocalServer backend = LocalServer.backend(workspace);
        backend.running().ifPresent(process -> {
            Terminal.say("Stopping the server first...");
            backend.stop(process);
        });
        // Data to protect: the local database, or a server database named in the environment.
        if (Files.isDirectory(workspace.dataDir().resolve("local-db")) || System.getenv("BAOBAB_DATASOURCE_URL") != null) {
            Path backup = Backups.create(workspace, null, true);
            Terminal.say("Backed up first: " + backup + ". To undo, restore it with baobab restore and set the old version back.");
        }
        try {
            for (Map.Entry<Path, String> pom : moved.entrySet()) Files.writeString(pom.getKey(), pom.getValue());
        } catch (IOException error) {
            throw new UncheckedIOException(error);
        }
    }

    private record AppPom(Path pom, String text) {
    }

    private static List<AppPom> appPoms(Workspace workspace) {
        List<AppPom> poms = new ArrayList<>();
        try (var apps = Files.list(workspace.apps())) {
            for (Path app : apps.sorted().toList()) {
                Path pom = app.resolve("pom.xml");
                if (Files.isRegularFile(pom)) poms.add(new AppPom(pom, Files.readString(pom)));
            }
        } catch (IOException error) {
            throw new UncheckedIOException(error);
        }
        return poms;
    }

    /** Copies the runtime's Maven wrapper, which builds the project's apps, into the project. */
    static void copyWrapper(Path dir, Path home) throws IOException {
        for (String file : RuntimeLayout.MAVEN_WRAPPER) {
            Path copy = dir.resolve(file);
            Files.createDirectories(copy.getParent());
            Files.copy(home.resolve("maven").resolve(file), copy, StandardCopyOption.REPLACE_EXISTING);
            if (file.equals("mvnw")) copy.toFile().setExecutable(true, false);
        }
    }

    /** A project whose baobab.json was written by hand gets the Maven wrapper the first time a command runs in it. */
    static Path withWrapper(Path dir, Path home) {
        if (!Files.isRegularFile(dir.resolve("mvnw")) && Files.isDirectory(home.resolve("maven"))) {
            try {
                copyWrapper(dir, home);
            } catch (IOException error) {
                throw new UncheckedIOException(error);
            }
        }
        return home;
    }

    /** The folder where downloaded runtimes are kept: BAOBAB_HOME, or .baobab in the user's home folder. */
    static Path runtimes() {
        String configured = System.getenv("BAOBAB_HOME");
        Path home = configured != null && !configured.isBlank() ? Path.of(configured) : Path.of(System.getProperty("user.home"), ".baobab");
        return home.resolve("runtimes");
    }

    /** The runtime of {@code version}, downloaded and checked against its published checksum the first time. */
    static Path ensure(String version) {
        return ensure(version, runtimes(), System.getenv().getOrDefault("BAOBAB_RELEASES", RELEASES));
    }

    static Path ensure(String version, Path runtimes, String base) {
        Path home = runtimes.resolve(version);
        if (Files.isRegularFile(home.resolve("baobab-server/server.jar"))) return home;
        String name = "baobab-runtime-" + version + ".zip";
        String url = base + "/v" + version + "/" + name;
        Terminal.say("Downloading Baobab " + version + " (once per computer)...");
        try {
            Files.createDirectories(home.getParent());
            Path download = Files.createTempFile(home.getParent(), name, ".part");
            Path unpacked = Files.createTempDirectory(home.getParent(), version + ".");
            try {
                // HTTP/1.1: release downloads are large and redirected, and long HTTP/2 transfers can be cut off.
                HttpClient http = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).followRedirects(HttpClient.Redirect.NORMAL).build();
                String expected = fetch(http, url + ".sha256", HttpResponse.BodyHandlers.ofString()).strip().split("\\s+")[0];
                resume(http, url, download);
                MessageDigest sha = MessageDigest.getInstance("SHA-256");
                try (InputStream in = new DigestInputStream(Files.newInputStream(download), sha)) {
                    in.transferTo(OutputStream.nullOutputStream());
                }
                if (!HexFormat.of().formatHex(sha.digest()).equalsIgnoreCase(expected)) {
                    throw new BaobabConfigurationException("The download of Baobab " + version + " does not match its checksum. Try again.");
                }
                unzip(download, unpacked);
                Files.move(unpacked, home, StandardCopyOption.ATOMIC_MOVE);
            } finally {
                Files.deleteIfExists(download);
                if (Files.exists(unpacked)) AppSources.delete(unpacked);
            }
            return home;
        } catch (IOException error) {
            throw new BaobabConfigurationException("Could not download Baobab " + version + " from " + url + ": " + error.getMessage());
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new BaobabConfigurationException("The download of Baobab " + version + " was interrupted.");
        }
    }

    /**
     * Downloads {@code url} into {@code file}, carrying on from where a dropped connection stopped, up to five times,
     * and showing progress on a terminal, since a runtime is large.
     */
    private static void resume(HttpClient http, String url, Path file) throws IOException, InterruptedException {
        IOException last = null;
        for (int attempt = 1; attempt <= 5; attempt++) {
            long have = Files.size(file);
            HttpRequest.Builder request = HttpRequest.newBuilder(URI.create(url)).GET();
            if (have > 0) request.header("Range", "bytes=" + have + "-");
            try {
                HttpResponse<InputStream> response = http.send(request.build(), HttpResponse.BodyHandlers.ofInputStream());
                int status = response.statusCode();
                if (status == 404) throw new BaobabConfigurationException("Baobab has no release " + url.replaceAll(".*/v([^/]+)/.*", "$1") + " to download (" + url + ").");
                if (status == 416) return; // Already complete.
                if (status != 200 && status != 206) throw new IOException("HTTP " + status);
                boolean append = status == 206;
                long total = response.headers().firstValueAsLong("Content-Length").orElse(-1) + (append ? have : 0);
                try (InputStream in = response.body();
                     var out = Files.newOutputStream(file, append ? new OpenOption[]{StandardOpenOption.APPEND}
                             : new OpenOption[]{StandardOpenOption.TRUNCATE_EXISTING})) {
                    byte[] buffer = new byte[1 << 16];
                    long written = append ? have : 0;
                    long shown = 0;
                    for (int read; (read = in.read(buffer)) >= 0; ) {
                        out.write(buffer, 0, read);
                        written += read;
                        if (Terminal.interactive() && written - shown >= 10_000_000) {
                            shown = written;
                            Terminal.say("  " + written / 1_000_000 + (total > 0 ? " of " + total / 1_000_000 : "") + " MB");
                        }
                    }
                }
                return;
            } catch (IOException dropped) {
                last = dropped;
                if (attempt < 5) Terminal.say("The download stopped (" + dropped.getMessage() + "); carrying on.");
            }
        }
        throw last;
    }

    private static <T> T fetch(HttpClient http, String url, HttpResponse.BodyHandler<T> body) throws IOException, InterruptedException {
        HttpResponse<T> response = http.send(HttpRequest.newBuilder(URI.create(url)).GET().build(), body);
        if (response.statusCode() == 404) {
            throw new BaobabConfigurationException("Baobab has no release " + url.replaceAll(".*/v([^/]+)/.*", "$1") + " to download (" + url + ").");
        }
        if (response.statusCode() != 200) throw new IOException("HTTP " + response.statusCode());
        return response.body();
    }

    /** Unpacks the runtime's single top folder into {@code target}; scripts in bin stay runnable. */
    static void unzip(Path zip, Path target) throws IOException {
        try (ZipInputStream in = new ZipInputStream(Files.newInputStream(zip))) {
            for (ZipEntry entry; (entry = in.getNextEntry()) != null; ) {
                String name = entry.getName().replace('\\', '/');
                int slash = name.indexOf('/');
                if (slash < 0 || slash == name.length() - 1) continue; // The top folder itself.
                Path file = target.resolve(name.substring(slash + 1)).normalize();
                if (!file.startsWith(target)) throw new BaobabConfigurationException("The download holds a file outside its folder: " + name);
                if (entry.isDirectory()) {
                    Files.createDirectories(file);
                    continue;
                }
                Files.createDirectories(file.getParent());
                Files.copy(in, file, StandardCopyOption.REPLACE_EXISTING);
                if (name.contains("/bin/") && !name.endsWith(".cmd")) file.toFile().setExecutable(true, false);
            }
        }
    }
}
