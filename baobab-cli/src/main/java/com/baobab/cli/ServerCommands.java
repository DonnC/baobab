package com.baobab.cli;

import com.baobab.cli.support.Shell;
import com.baobab.cli.support.Terminal;
import com.baobab.core.exception.BaobabConfigurationException;
import com.baobab.core.exception.BaobabValidationException;
import java.util.ArrayList;
import picocli.CommandLine.Command;
import picocli.CommandLine.Option;

import java.io.IOException;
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

    @Command(name = "build", description = "Build what changed: the framework, apps and their portals, and Desk. Starts nothing.")
    static final class Build implements Callable<Integer> {
        @Option(names = "--all", description = "Build everything, changed or not.")
        boolean all;

        @Option(names = "--layout", paramLabel = "DIR",
                description = "Also lay out a runnable server in DIR: server, Desk, the installed apps and the arguments that start them, as the Docker image does.")
        Path layout;

        @Override
        public Integer call() {
            Workspace workspace = Workspace.current();
            workspace.requireDevelopment("build");
            Builds builds = new Builds(workspace);
            return workspace.exclusively(() -> {
                List<String> parts = all ? builds.withApps(List.copyOf(builds.parts(true).keySet())) : builds.changed(true);
                if (parts.isEmpty()) {
                    Terminal.say("Nothing changed since the last build.");
                } else {
                    builds.build(parts);
                    Terminal.ok("Built " + String.join(", ", parts.stream().map(part -> part.replaceFirst("^(app|portal):", "")).toList()) + ".");
                }
                if (layout != null) {
                    RuntimeLayout.write(workspace, layout);
                    Terminal.ok("Laid out a runnable server in " + layout + "; start it with " + layout.resolve("bin/baobab-server") + ".");
                }
                return 0;
            });
        }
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
            Workspace workspace = Project.currentOrCreate();
            workspace.requireDevelopment("up");
            if (deskDev && workspace.isProject()) throw new BaobabValidationException("--desk-dev is for working on Desk in a Baobab clone.");
            Builds builds = new Builds(workspace);
            workspace.exclusively(() -> {
                if (workspace.isProject()) Project.followPin(workspace);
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
            List<String> arguments = new ArrayList<>(AppLibraries.serverArguments(workspace, jar));
            LocalSettings local = LocalSettings.of(workspace);
            if (local.exists()) {
                arguments.add(local.serverArgument());
                if (local.readableByOthers()) {
                    Terminal.say(Terminal.dim(local.file() + " can be read by others on this computer: chmod 600 it."));
                }
            }
            LocalRedis.State redis = LocalRedis.state(local);
            if (redis != LocalRedis.State.READY) {
                arguments.add("--baobab.redis.enabled=false");
                String address = LocalRedis.address(local);
                Terminal.say(Terminal.dim(redis == LocalRedis.State.NEEDS_PASSWORD
                        ? "Redis at " + address + " wants a password: put baobab.redis.url=redis://:PASSWORD@" + address
                                + " in .baobab/" + LocalSettings.FILE + ". Until then shared caches and locks stay in this server's memory."
                        : "No Redis at " + address + ": shared caches and locks stay in this server's memory. Start one with "
                                + "docker run -d --name baobab-redis --restart unless-stopped -p 127.0.0.1:6379:6379 redis:8 --appendonly yes"));
            }
            if (!deskDev) {
                arguments.add("--baobab.runtime.desk-path=" + workspace.deskBrowser().toAbsolutePath());
                arguments.add("--baobab.notifications.site-url=http://127.0.0.1:" + LocalServer.SERVER_PORT + "/desk-ui");
            } else {
                // Links in mail and from portals go to the Desk dev server.
                arguments.add("--baobab.notifications.site-url=" + DESK_DEV_URL);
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
            workspace.requireDevelopment("down");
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
            if (workspace.isServer()) return serverStatus(workspace);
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

        /** A server folder's server is started by a service manager, so its port is all there is to look at. */
        private static int serverStatus(Workspace workspace) {
            int port = LocalServer.port(workspace);
            boolean listening = LocalServer.listening(port);
            boolean ready = listening && LocalServer.ready(port);
            Terminal.table(List.of("", "State", "Open"), List.of(List.of("Server", ready ? "ready" : listening ? "starting" : "not running",
                    "http://127.0.0.1:" + port + "/desk-ui/login")));
            Terminal.say("Baobab " + workspace.frameworkVersion() + ". Apps: " + String.join(", ",
                    workspace.loadedApps().stream().map(app -> app.appId()).toList().isEmpty() ? List.of("none")
                            : workspace.loadedApps().stream().map(app -> app.appId()).toList()));
            if (!listening) Terminal.say("Start it with bin/baobab-server, or your service manager.");
            return ready ? 0 : 3;
        }
    }
}
