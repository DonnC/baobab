package com.baobab.cli;

import com.baobab.cli.support.Shell;
import com.baobab.core.exception.BaobabConfigurationException;
import com.baobab.core.module.InstalledAppsState.InstalledAppEntry;
import com.baobab.core.utils.BaobabJsonUtils;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.Socket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Properties;
import java.util.concurrent.TimeUnit;

/**
 * A process `baobab up` started and tracks in {@code .baobab/state/<name>.json}: the backend or the Desk dev server.
 * It only stops a process it can tell is still the one it started; it never touches anything else.
 */
final class LocalServer {

    static final int SERVER_PORT = 8080;
    static final int DESK_DEV_PORT = 4200;
    private static final String READY = "http://127.0.0.1:" + SERVER_PORT + "/actuator/health/readiness";
    private static final List<String> FAILED = List.of("APPLICATION FAILED TO START", "Application run failed");

    private final Workspace workspace;
    private final String name;
    /** Text one of which the process's command line holds; Angular renames its process to `ng serve`. */
    private final List<String> markers;

    private LocalServer(Workspace workspace, String name, String... markers) {
        this.workspace = workspace;
        this.name = name;
        this.markers = List.of(markers);
    }

    /** The backend, recognised by the server jar in its command. */
    static LocalServer backend(Workspace workspace) {
        return new LocalServer(workspace, "engine", workspace.root().resolve("baobab-server/target").toString());
    }

    /** The Angular dev server for working on Desk itself. */
    static LocalServer deskDev(Workspace workspace) {
        return new LocalServer(workspace, "desk", "ng.js", "ng serve");
    }

    Path log() {
        return workspace.log(name + ".out.log");
    }

    private Path stateFile() {
        return workspace.state(name + ".json");
    }

    Map<String, Object> state() {
        try {
            return Files.isRegularFile(stateFile()) ? BaobabJsonUtils.toMap(Files.readString(stateFile())) : Map.of();
        } catch (IOException error) {
            throw new UncheckedIOException(error);
        }
    }

    /** The running process, when it is still the one that was started. */
    Optional<ProcessHandle> running() {
        Map<String, Object> state = state();
        if (!(state.get("pid") instanceof Number pid)) return Optional.empty();
        Optional<ProcessHandle> handle = ProcessHandle.of(pid.longValue()).filter(ProcessHandle::isAlive);
        if (handle.isEmpty()) {
            forget();
            return Optional.empty();
        }
        ProcessHandle.Info info = handle.get().info();
        Object started = state.get("started");
        boolean same = started != null && info.startInstant().isPresent()
                ? info.startInstant().get().toString().equals(started)
                : info.commandLine().map(line -> markers.stream().anyMatch(line::contains))
                        // A renamed process shows only its program; it must be the one that was started.
                        .orElseGet(() -> info.command().filter(program -> String.valueOf(state.get("command"))
                                .startsWith(program + " ")).isPresent());
        if (!same) {
            throw new BaobabConfigurationException("Process " + pid + " is no longer the " + label()
                    + " baobab started. Delete " + stateFile() + " if you are sure, then try again.");
        }
        return handle;
    }

    String label() {
        return name.equals("engine") ? "Baobab server" : "Desk dev server";
    }

    /** The app list the running backend was started with, to tell when it needs a restart. */
    @SuppressWarnings("unchecked")
    List<String> startedApps() {
        Object apps = state().get("apps");
        return apps instanceof List<?> list ? list.stream().map(String::valueOf).toList() : List.of();
    }

    static List<String> appIds(List<InstalledAppEntry> apps) {
        return apps.stream().map(app -> app.appId() + "@" + app.installOrder() + (app.sampleData() ? "+sample" : "")).toList();
    }

    /** Starts the backend in the background; Ctrl+C in this terminal does not reach it. */
    ProcessHandle startBackend(List<String> serverArguments) {
        List<String> command = new ArrayList<>();
        command.add(ProcessHandle.current().info().command().orElse("java"));
        command.add("-XX:+UseCompactObjectHeaders");
        command.add("-Dbaobab.bootstrap.workspaceRoot=" + workspace.root());
        // baobab down asks for a clean stop through this file; Windows has no polite stop signal.
        command.add("-Dbaobab.local.stop-file=" + stopRequest());
        // On Windows, Ctrl+C reaches every program in the terminal; the shell keeps it away elsewhere (see start).
        if (Shell.isWindows()) command.add("-Dbaobab.local.ignore-interrupt=true");
        command.addAll(serverArguments);
        command.add("--spring.profiles.active=local");
        return start(command, workspace.root(), Map.of("apps", appIds(workspace.loadedApps())));
    }

    ProcessHandle startDeskDev() {
        Path node = Shell.require("node", "Install Node.js to run the Desk dev server.");
        Path desk = workspace.root().resolve("desk");
        List<String> command = new ArrayList<>(List.of(node.toString()));
        if (Shell.isWindows()) command.addAll(List.of("--require", ignoreInterruptShim().toString()));
        command.addAll(List.of(desk.resolve("node_modules/@angular/cli/bin/ng.js").toString(), "serve",
                "--host", "127.0.0.1", "--port", String.valueOf(DESK_DEV_PORT)));
        return start(command, desk, Map.of());
    }

    private ProcessHandle start(List<String> command, Path dir, Map<String, Object> extra) {
        List<String> launch = new ArrayList<>();
        if (!Shell.isWindows()) {
            // An ignored signal stays ignored after exec, so the server outlives Ctrl+C and a closed terminal.
            launch.addAll(List.of("/bin/sh", "-c", "trap '' INT HUP; exec \"$@\"", "baobab"));
        }
        launch.addAll(command);
        try {
            Files.createDirectories(log().getParent());
            Process process = new ProcessBuilder(launch).directory(dir.toFile()).redirectErrorStream(true)
                    .redirectOutput(ProcessBuilder.Redirect.appendTo(log().toFile()))
                    .redirectInput(ProcessBuilder.Redirect.from(Shell.isWindows() ? Path.of("NUL").toFile() : Path.of("/dev/null").toFile()))
                    .start();
            ProcessHandle handle = process.toHandle();
            Map<String, Object> state = new LinkedHashMap<>();
            state.put("pid", handle.pid());
            state.put("started", handle.info().startInstant().map(Instant::toString).orElse(null));
            state.put("command", String.join(" ", command));
            state.put("log_path", log().toString());
            state.putAll(extra);
            Files.createDirectories(stateFile().getParent());
            Files.writeString(stateFile(), BaobabJsonUtils.toPrettyJson(state) + "\n");
            return handle;
        } catch (IOException error) {
            throw new BaobabConfigurationException("Cannot start the " + label() + ": " + error.getMessage(), error);
        }
    }

    void stop(ProcessHandle process) {
        // Helpers it started (the Desk dev server's build workers) would otherwise keep running and hold their ports.
        List<ProcessHandle> helpers = process.descendants().toList();
        if (Shell.isWindows() && name.equals("engine")) {
            askToStop(process);
        } else {
            process.destroy();
        }
        helpers.forEach(ProcessHandle::destroy);
        try {
            process.onExit().get(30, TimeUnit.SECONDS);
        } catch (Exception notYet) {
            throw new BaobabConfigurationException("The " + label() + " (process " + process.pid()
                    + ") did not stop within 30 seconds. Its state is kept in " + stateFile() + ".");
        }
        forget();
    }

    /** Windows: asks the server to stop cleanly through its stop file, and ends it only if it hasn't within 20 seconds. */
    private void askToStop(ProcessHandle process) {
        try {
            Files.createDirectories(stopRequest().getParent());
            Files.writeString(stopRequest(), "stop\n");
            process.onExit().get(20, TimeUnit.SECONDS);
        } catch (Exception notYet) {
            process.destroy();
        }
    }

    private Path stopRequest() {
        return workspace.state(name + ".stop");
    }

    /** Node loads this before the Desk dev server on Windows, so Ctrl+C in the terminal leaves it running. */
    private Path ignoreInterruptShim() {
        Path shim = workspace.state("ignore-interrupt.cjs");
        try {
            Files.createDirectories(shim.getParent());
            Files.writeString(shim, "process.on('SIGINT', () => {});\n");
        } catch (IOException error) {
            throw new UncheckedIOException(error);
        }
        return shim;
    }

    void forget() {
        try {
            Files.deleteIfExists(stateFile());
        } catch (IOException error) {
            throw new UncheckedIOException(error);
        }
    }

    /** Waits until the backend answers ready; fails early, with the cause it logged, when it cannot start. */
    void awaitBackend(ProcessHandle process, long logOffset, Duration timeout) {
        HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build();
        Instant deadline = Instant.now().plus(timeout);
        while (Instant.now().isBefore(deadline)) {
            if (!process.isAlive()) {
                throw new BaobabConfigurationException("The Baobab server stopped while starting." + cause(logOffset) + " Full log: " + log());
            }
            String written = since(logOffset);
            if (FAILED.stream().anyMatch(written::contains)) {
                throw new BaobabConfigurationException("The Baobab server failed to start." + cause(logOffset) + " Full log: " + log());
            }
            try {
                HttpResponse<String> answer = client.send(HttpRequest.newBuilder(URI.create(READY)).timeout(Duration.ofSeconds(2)).build(),
                        HttpResponse.BodyHandlers.ofString());
                if (answer.statusCode() == 200 && answer.body().contains("\"UP\"")) return;
            } catch (IOException notYet) {
                // Not listening yet.
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                throw new BaobabConfigurationException("Stopped waiting for the Baobab server; it keeps starting. `baobab status` shows when it is ready.");
            }
            pause();
        }
        throw new BaobabConfigurationException("The Baobab server was not ready within " + timeout.toSeconds() + " seconds."
                + cause(logOffset) + " Full log: " + log());
    }

    /** Waits until something answers on the Desk dev server's port. */
    void awaitPort(ProcessHandle process, int port, Duration timeout) {
        Instant deadline = Instant.now().plus(timeout);
        while (Instant.now().isBefore(deadline)) {
            if (!process.isAlive()) throw new BaobabConfigurationException("The " + label() + " stopped while starting. Full log: " + log());
            if (listening(port)) return;
            pause();
        }
        throw new BaobabConfigurationException("The " + label() + " was not ready within " + timeout.toSeconds() + " seconds. Full log: " + log());
    }

    static boolean listening(int port) {
        try (Socket ignored = new Socket("127.0.0.1", port)) {
            return true;
        } catch (IOException closed) {
            return false;
        }
    }

    /**
     * Whether Baobab runs here: the server this command started, or in a server folder, whatever answers on the
     * folder's port, since a service manager starts it there.
     */
    static boolean serving(Workspace workspace) {
        return workspace.isServer() ? listening(port(workspace)) : backend(workspace).running().isPresent();
    }

    /** The port the server listens on: server.port in a server folder's settings, or SERVER_PORT. */
    static int port(Workspace workspace) {
        if (!workspace.isServer()) return SERVER_PORT;
        Properties properties = new Properties();
        try (var in = Files.newInputStream(workspace.root().resolve("config/baobab.properties"))) {
            properties.load(in);
            String port = Database.placeholders(properties.getProperty("server.port", ""), System.getenv());
            return port.isBlank() ? SERVER_PORT : Integer.parseInt(port);
        } catch (IOException | NumberFormatException unreadable) {
            return SERVER_PORT;
        }
    }

    static boolean ready() {
        return ready(SERVER_PORT);
    }

    static boolean ready(int port) {
        try {
            HttpResponse<String> answer = HttpClient.newHttpClient().send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/actuator/health/readiness"))
                    .timeout(Duration.ofSeconds(2)).build(), HttpResponse.BodyHandlers.ofString());
            return answer.statusCode() == 200 && answer.body().contains("\"UP\"");
        } catch (IOException notReady) {
            return false;
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    private String since(long offset) {
        try {
            byte[] all = Files.isRegularFile(log()) ? Files.readAllBytes(log()) : new byte[0];
            int from = (int) Math.min(Math.max(offset, all.length - 400_000L), all.length);
            return new String(all, from, all.length - from);
        } catch (IOException error) {
            return "";
        }
    }

    /** The deepest `Caused by:` logged since the start, which usually names what to fix. */
    private String cause(long offset) {
        String cause = null;
        for (String line : since(offset).split("\n")) {
            String plain = line.replaceAll("\u001b\\[[0-9;]*m", "").strip();
            if (plain.startsWith("Caused by:")) cause = plain.substring("Caused by:".length()).strip();
        }
        if (cause == null) return "";
        int colon = cause.indexOf(": ");
        return " " + (colon > 0 ? cause.substring(colon + 2) : cause);
    }

    private static void pause() {
        try {
            Thread.sleep(500);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new BaobabConfigurationException("Stopped waiting.");
        }
    }
}
