package com.baobab.cli;

import com.baobab.cli.support.Shell;
import com.baobab.cli.support.Terminal;
import picocli.CommandLine.Command;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.Callable;
import java.util.concurrent.TimeUnit;

/** Checks what a clone or project needs to build and run Baobab, and says how to fix what is missing. */
@Command(name = "doctor", description = "Check what this machine and workspace need to build and run Baobab.")
final class DoctorCommand implements Callable<Integer> {

    private record Check(String what, boolean ok, String detail) {
    }

    @Override
    public Integer call() {
        List<Check> checks = new ArrayList<>();
        checks.add(new Check("Java 25 or later", Runtime.version().feature() >= 25, "Java " + Runtime.version()));
        Workspace workspace = null;
        try {
            workspace = Workspace.current();
            checks.add(new Check("Baobab clone, project or server folder", true, workspace.isServer()
                    ? workspace.root() + " (server folder, Baobab " + workspace.frameworkVersion() + ")"
                    : workspace.isProject()
                    ? workspace.root() + " (project on Baobab " + Project.pin(workspace.root()) + ", runtime " + workspace.runtime() + ")"
                    : workspace.root() + " (clone)"));
        } catch (RuntimeException outside) {
            checks.add(new Check("Baobab clone, project or server folder", false, outside.getMessage()));
        }
        if (workspace != null) {
            checks.add(new Check("Maven wrapper", Files.isExecutable(workspace.mavenWrapper()), workspace.mavenWrapper().toString()));
        }
        Optional<String> node = Shell.find("node").map(path -> output(path.toString(), "--version"));
        checks.add(new Check("Node.js 22.22.3, 24.15 or 26 (builds Desk and portals)", node.map(DoctorCommand::nodeSupported).orElse(false),
                node.orElse("not found")));
        Optional<Path> git = Shell.find("git");
        checks.add(new Check("git (installs apps from git)", git.isPresent(), git.map(Path::toString).orElse("not found")));
        boolean ours = workspace != null && LocalServer.backend(workspace).running().isPresent();
        checks.add(new Check("Port " + LocalServer.SERVER_PORT + " free or used by this Baobab",
                ours || !LocalServer.listening(LocalServer.SERVER_PORT), ours ? "this Baobab is running" : "-"));

        Terminal.table(List.of("Check", "Result", "Detail"), checks.stream()
                .map(check -> List.of(check.what(), check.ok() ? "ok" : "MISSING", check.detail())).toList());
        boolean healthy = checks.stream().allMatch(Check::ok);
        if (healthy) Terminal.ok("Ready to build and run Baobab.");
        return healthy ? 0 : 1;
    }

    static boolean nodeSupported(String version) {
        String[] parts = version.replaceFirst("^v", "").trim().split("\\.");
        try {
            int major = Integer.parseInt(parts[0]);
            int minor = parts.length > 1 ? Integer.parseInt(parts[1]) : 0;
            int patch = parts.length > 2 ? Integer.parseInt(parts[2]) : 0;
            return major >= 26 || major == 24 && minor >= 15 || major == 22 && (minor > 22 || minor == 22 && patch >= 3);
        } catch (NumberFormatException unknown) {
            return false;
        }
    }

    private static String output(String... command) {
        try {
            Process process = new ProcessBuilder(command).redirectErrorStream(true).start();
            if (!process.waitFor(10, TimeUnit.SECONDS)) {
                process.destroy();
                return "?";
            }
            return new String(process.getInputStream().readAllBytes()).strip();
        } catch (IOException | InterruptedException error) {
            return "?";
        }
    }
}
