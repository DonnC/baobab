package com.baobab.cli;

import com.baobab.cli.support.Shell;
import com.baobab.cli.support.Terminal;
import com.baobab.core.exception.BaobabConfigurationException;
import picocli.CommandLine.Command;
import picocli.CommandLine.Option;

import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.Callable;

/** Start, stop and watch the local Baobab of a clone. */
final class ServerCommands {

    static final String DESK_URL = "http://127.0.0.1:" + LocalServer.SERVER_PORT + "/desk-ui/login";
    static final String DESK_DEV_URL = "http://127.0.0.1:" + LocalServer.DESK_DEV_PORT;

    private ServerCommands() {
    }

    @Command(name = "up", description = {"Build what changed and start Baobab with Desk.",
            "The first run builds everything; later runs only what changed. Tests are not run: use Maven for those."})
    static final class Up implements Callable<Integer> {
        @Option(names = "--watch", description = "Keep watching: rebuild and restart when you change code, metadata or Desk.")
        boolean watch;

        @Option(names = "--desk-dev", description = "Run Desk from the Angular dev server on port 4200, for working on Desk itself.")
        boolean deskDev;

        @Option(names = "--timeout", defaultValue = "300", description = "Seconds to wait for the server to be ready (default: ${DEFAULT-VALUE}).")
        int timeout;

        @Override
        public Integer call() {
            Workspace workspace = Workspace.current();
            Builds builds = new Builds(workspace);
            workspace.exclusively(() -> {
                bringUp(workspace, builds, builds.changed(!deskDev), deskDev, Duration.ofSeconds(timeout));
                return null;
            });
            Terminal.ok("Baobab is ready");
            Terminal.say("Desk: " + (deskDev ? DESK_DEV_URL : DESK_URL));
            Terminal.say("API:  http://127.0.0.1:" + LocalServer.SERVER_PORT);
            Terminal.say(Terminal.dim("For development only: demo sign-ins are on. Logs: baobab logs. Stop: baobab down."));
            if (watch) watch(workspace, builds);
            return 0;
        }

        private void watch(Workspace workspace, Builds builds) {
            Terminal.say("Watching for changes. Ctrl+C stops watching; Baobab keeps running.");
            Map<String, Map<Path, Long>> seen = Watcher.look(builds, !deskDev);
            while (!Thread.currentThread().isInterrupted()) {
                try {
                    Thread.sleep(1000);
                } catch (InterruptedException stop) {
                    return;
                }
                Map<String, Map<Path, Long>> now = Watcher.settled(builds, !deskDev);
                List<String> changed = Watcher.changed(workspace, seen, now);
                seen = now;
                if (changed.isEmpty()) continue;
                try {
                    workspace.exclusively(() -> {
                        bringUp(workspace, builds, changed, deskDev, Duration.ofSeconds(timeout));
                        return null;
                    });
                    Terminal.ok(changed.equals(List.of(Builds.DESK)) ? "Desk rebuilt: reload the page." : "Rebuilt and restarted: "
                            + String.join(", ", changed.stream().map(part -> part.replace("app:", "")).toList()));
                } catch (BaobabConfigurationException failed) {
                    Terminal.error(failed.getMessage());
                    Terminal.say("Fix it and save again.");
                }
            }
        }
    }

    /** Builds {@code changed}, then starts the backend, or restarts it when its code or apps changed. */
    static void bringUp(Workspace workspace, Builds builds, List<String> changed, boolean deskDev, Duration timeout) {
        LocalServer backend = LocalServer.backend(workspace);
        Optional<ProcessHandle> running = backend.running();
        changed = builds.withApps(changed);
        if (!changed.isEmpty()) builds.build(changed); // A failed build leaves the running server as it was.
        boolean restart = running.isPresent() && (changed.stream().anyMatch(part -> !part.equals(Builds.DESK))
                || !backend.startedApps().equals(LocalServer.appIds(workspace.loadedApps())));
        if (restart) {
            Terminal.say("Restarting the server...");
            backend.stop(running.get());
            running = Optional.empty();
        }
        if (running.isEmpty()) {
            requireFree(LocalServer.SERVER_PORT);
            Path jar = workspace.serverJar();
            if (jar == null) throw new BaobabConfigurationException("The server was not built. Run baobab up again.");
            List<String> arguments = new java.util.ArrayList<>(AppLibraries.serverArguments(workspace, jar));
            if (!deskDev) {
                arguments.add("--baobab.runtime.desk-path=" + Builds.deskOutput() + "/browser");
                arguments.add("--baobab.notifications.site-url=http://127.0.0.1:" + LocalServer.SERVER_PORT + "/desk-ui");
            }
            long offset = Shell.size(backend.log());
            Terminal.say("Starting the server...");
            ProcessHandle started = backend.startBackend(arguments);
            try {
                backend.awaitBackend(started, offset, timeout);
            } catch (RuntimeException failed) {
                backend.stop(started); // Only what this command started.
                throw failed;
            }
        }
        if (deskDev) {
            LocalServer desk = LocalServer.deskDev(workspace);
            if (desk.running().isEmpty()) {
                requireFree(LocalServer.DESK_DEV_PORT);
                Terminal.say("Starting the Desk dev server...");
                desk.awaitPort(desk.startDeskDev(), LocalServer.DESK_DEV_PORT, timeout);
            }
        }
    }

    private static void requireFree(int port) {
        for (int tries = 0; LocalServer.listening(port); tries++) {
            if (tries == 10) {
                throw new BaobabConfigurationException("Port " + port + " is in use by a program baobab did not start. Stop it and try again.");
            }
            try {
                Thread.sleep(500); // A server just stopped can hold its port for a moment.
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                return;
            }
        }
    }

    @Command(name = "down", description = "Stop Baobab. Data, files and apps are kept.")
    static final class Down implements Callable<Integer> {
        @Override
        public Integer call() {
            Workspace workspace = Workspace.current();
            boolean stopped = workspace.exclusively(() -> {
                boolean any = false;
                for (LocalServer server : List.of(LocalServer.deskDev(workspace), LocalServer.backend(workspace))) {
                    Optional<ProcessHandle> process = server.running();
                    if (process.isPresent()) {
                        server.stop(process.get());
                        any = true;
                    }
                }
                return any;
            });
            Terminal.say(stopped ? "Baobab stopped. Data, files and apps are kept." : "Baobab was not running.");
            return 0;
        }
    }

    @Command(name = "status", description = "Show whether Baobab is running and ready, and where to open it.")
    static final class Status implements Callable<Integer> {
        @Override
        public Integer call() {
            Workspace workspace = Workspace.current();
            LocalServer backend = LocalServer.backend(workspace);
            Optional<ProcessHandle> server = backend.running();
            Optional<ProcessHandle> desk = LocalServer.deskDev(workspace).running();
            if (server.isEmpty()) {
                Terminal.say("Baobab is not running. Start it with: baobab up");
                return 3;
            }
            boolean ready = LocalServer.ready();
            Terminal.table(List.of("", "State", "Process", "Open"), List.of(
                    List.of("Server", ready ? "ready" : "starting", String.valueOf(server.get().pid()),
                            "http://127.0.0.1:" + LocalServer.SERVER_PORT),
                    List.of("Desk", ready ? "ready" : "starting", desk.map(process -> String.valueOf(process.pid())).orElse("-"),
                            desk.isPresent() ? DESK_DEV_URL : DESK_URL)));
            List<String> apps = workspace.loadedApps().stream().map(app -> app.appId()).toList();
            Terminal.say("Apps: " + (apps.isEmpty() ? "none" : String.join(", ", apps)));
            return ready ? 0 : 3;
        }
    }

    @Command(name = "logs", description = "Show the server's latest log lines.")
    static final class Logs implements Callable<Integer> {
        @Option(names = {"-n", "--lines"}, defaultValue = "50", description = "How many lines (default: ${DEFAULT-VALUE}).")
        int lines;

        @Option(names = {"-f", "--follow"}, description = "Keep showing new lines until Ctrl+C.")
        boolean follow;

        @Option(names = "--desk", description = "The Desk dev server's log instead.")
        boolean desk;

        @Override
        public Integer call() throws IOException, InterruptedException {
            Workspace workspace = Workspace.current();
            Path log = (desk ? LocalServer.deskDev(workspace) : LocalServer.backend(workspace)).log();
            if (!Files.isRegularFile(log)) {
                Terminal.say("No log yet: " + log);
                return 0;
            }
            Shell.tail(log, lines).forEach(Terminal::say);
            if (!follow) return 0;
            try (RandomAccessFile file = new RandomAccessFile(log.toFile(), "r")) {
                long position = file.length();
                while (true) {
                    if (file.length() < position) position = 0; // Started over.
                    file.seek(position);
                    for (String line = file.readLine(); line != null; line = file.readLine()) {
                        System.out.println(new String(line.getBytes(java.nio.charset.StandardCharsets.ISO_8859_1),
                                java.nio.charset.StandardCharsets.UTF_8));
                    }
                    position = file.getFilePointer();
                    Thread.sleep(500);
                }
            }
        }
    }
}
