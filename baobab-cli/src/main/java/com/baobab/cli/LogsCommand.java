package com.baobab.cli;

import com.baobab.cli.support.Shell;
import com.baobab.cli.support.Terminal;
import java.util.function.Consumer;
import picocli.CommandLine.Command;
import picocli.CommandLine.Option;
import picocli.CommandLine.Parameters;

import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.function.Predicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The server's log, or only what one app's requests and code wrote: every entry names its origin, the app whose
 * request or job it belongs to. An entry is its first line and the lines under it, such as a stack trace.
 */
@Command(name = "logs", description = "Show the server's log, or one app's part of it, and keep following it with -f.")
final class LogsCommand implements Callable<Integer> {

    private static final Pattern ENTRY = Pattern.compile("^\\[\\d{4}-\\d{2}-\\d{2} [^]]+] (TRACE|DEBUG|INFO|WARN|ERROR) +\\[([^]]+)]");

    /** The lowest level shown; each includes the ones above it. */
    enum Level { trace, debug, info, warn, error }

    @Parameters(arity = "0..1", paramLabel = "APP", description = "Only this app's entries, such as task.")
    String app;

    @Option(names = {"-n", "--lines"}, defaultValue = "50", description = "How many entries (default: ${DEFAULT-VALUE}).")
    int lines;

    @Option(names = {"-f", "--follow"}, description = "Keep showing new entries until Ctrl+C.")
    boolean follow;

    @Option(names = {"-l", "--level"}, description = "The lowest level to show: ${COMPLETION-CANDIDATES}.")
    Level level;

    @Option(names = "--desk", description = "The Desk dev server's output instead.")
    boolean desk;

    @Override
    public Integer call() throws IOException, InterruptedException {
        Workspace workspace = Workspace.current();
        Path log = desk ? LocalServer.deskDev(workspace).log() : serverLog(workspace);
        if (!Files.isRegularFile(log)) {
            Terminal.say("No log yet: " + log);
            return 0;
        }
        Predicate<String> wanted = desk ? entry -> true : filter(app == null ? null : Apps.find(workspace, app).getValue().artifactId(), level);
        Deque<String> last = new ArrayDeque<>();
        entries(Files.readAllLines(log, StandardCharsets.UTF_8), wanted, entry -> {
            last.addLast(entry);
            if (last.size() > lines) last.removeFirst();
        });
        last.forEach(Terminal::say);
        if (follow) follow(log, wanted);
        return 0;
    }

    /** The file the server writes, without colours; the captured console when an older server wrote only that. */
    static Path serverLog(Workspace workspace) {
        Path file = workspace.dataDir().resolve("logs/baobab-server.log");
        return Files.isRegularFile(file) ? file : LocalServer.backend(workspace).log();
    }

    static Predicate<String> filter(String origin, Level lowest) {
        return entry -> {
            Matcher header = ENTRY.matcher(entry);
            if (!header.find()) return origin == null && lowest == null;
            boolean fromApp = origin == null || header.group(2).equals(origin);
            boolean highEnough = lowest == null || Level.valueOf(header.group(1).toLowerCase()).compareTo(lowest) >= 0;
            return fromApp && highEnough;
        };
    }

    /** Groups lines into entries and hands on the wanted ones; returns the lines of an entry still being written. */
    static List<String> entries(List<String> lines, Predicate<String> wanted, Consumer<String> out) {
        List<String> entry = new ArrayList<>();
        for (String line : lines) {
            if (!entry.isEmpty() && ENTRY.matcher(line).find()) {
                String text = String.join("\n", entry);
                if (wanted.test(text)) out.accept(text);
                entry.clear();
            }
            entry.add(line);
        }
        if (!entry.isEmpty()) {
            String text = String.join("\n", entry);
            if (wanted.test(text)) out.accept(text);
        }
        return entry;
    }

    private static void follow(Path log, Predicate<String> wanted) throws IOException, InterruptedException {
        long position = Files.size(log);
        StringBuilder partial = new StringBuilder();
        while (true) {
            long size = Files.isRegularFile(log) ? Files.size(log) : 0;
            if (size < position) position = 0; // The log rolled over or started again.
            if (size > position) {
                try (RandomAccessFile file = new RandomAccessFile(log.toFile(), "r")) {
                    file.seek(position);
                    byte[] bytes = new byte[(int) Math.min(size - position, 4 << 20)];
                    file.readFully(bytes);
                    position += bytes.length;
                    partial.append(new String(bytes, StandardCharsets.UTF_8));
                }
                int end = partial.lastIndexOf("\n");
                if (end >= 0) {
                    entries(List.of(partial.substring(0, end).split("\n", -1)), wanted, Terminal::say);
                    partial.delete(0, end + 1);
                }
            }
            Thread.sleep(500);
        }
    }
}
