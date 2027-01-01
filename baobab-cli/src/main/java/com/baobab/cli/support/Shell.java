package com.baobab.cli.support;

import com.baobab.core.exception.BaobabConfigurationException;

import java.io.File;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Stream;

/** Other programs: find them, run them to the end, read what they wrote. */
public final class Shell {

    private Shell() {
    }

    /** The program on PATH, as the shell would find it. */
    public static Optional<Path> find(String program) {
        String path = System.getenv("PATH");
        if (path == null) return Optional.empty();
        List<String> names = isWindows() ? List.of(program + ".cmd", program + ".exe", program) : List.of(program);
        return Stream.of(path.split(File.pathSeparator))
                .flatMap(dir -> names.stream().map(name -> Path.of(dir, name)))
                .filter(Files::isExecutable).findFirst();
    }

    public static Path require(String program, String why) {
        return find(program).orElseThrow(() -> new BaobabConfigurationException(program + " was not found. " + why));
    }

    /** Runs to the end with its output appended to {@code log}; returns the exit code. */
    public static int run(List<String> command, Path workingDir, Path log) {
        try {
            Files.createDirectories(log.getParent());
            Process process = new ProcessBuilder(command).directory(workingDir.toFile()).redirectErrorStream(true)
                    .redirectOutput(ProcessBuilder.Redirect.appendTo(log.toFile())).start();
            return process.waitFor();
        } catch (IOException error) {
            throw new BaobabConfigurationException("Cannot run " + command.getFirst() + ": " + error.getMessage(), error);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new BaobabConfigurationException("Stopped while running " + command.getFirst() + ".");
        }
    }

    /** What a short command prints, trimmed; empty when it is missing or fails. */
    public static String output(String... command) {
        if (find(command[0]).isEmpty()) return "";
        try {
            Process process = new ProcessBuilder(command).redirectErrorStream(true).start();
            String text = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8).strip();
            return process.waitFor() == 0 ? text : "";
        } catch (IOException error) {
            return "";
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return "";
        }
    }

    /** Runs with the terminal attached, for programs that talk to the user; returns the exit code. */
    public static int interactive(List<String> command, Path workingDir, Map<String, String> environment) {
        try {
            ProcessBuilder builder = new ProcessBuilder(command).directory(workingDir.toFile()).inheritIO();
            builder.environment().putAll(environment);
            return builder.start().waitFor();
        } catch (IOException error) {
            throw new BaobabConfigurationException("Cannot run " + command.getFirst() + ": " + error.getMessage(), error);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new BaobabConfigurationException("Stopped while running " + command.getFirst() + ".");
        }
    }

    /** The last {@code count} lines of a text file, or none when it is missing. */
    public static List<String> tail(Path file, int count) {
        if (!Files.isRegularFile(file)) return List.of();
        Deque<String> lines = new ArrayDeque<>();
        try (var reader = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
            for (String line = reader.readLine(); line != null; line = reader.readLine()) {
                lines.addLast(line);
                if (lines.size() > count) lines.removeFirst();
            }
        } catch (IOException error) {
            throw new UncheckedIOException(error);
        }
        return List.copyOf(lines);
    }

    public static long size(Path file) {
        try {
            return Files.isRegularFile(file) ? Files.size(file) : 0;
        } catch (IOException error) {
            return 0;
        }
    }

    public static boolean isWindows() {
        return System.getProperty("os.name").toLowerCase().startsWith("windows");
    }
}
