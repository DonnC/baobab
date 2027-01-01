package com.baobab.cli;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * What `baobab up --watch` compares between looks. Files the running server wrote itself (a save in Desk's form
 * builder, listed in {@code .baobab/dev/server-writes.log}) are already live, so they cause no rebuild.
 */
final class Watcher {

    private Watcher() {
    }

    static Map<String, Map<Path, Long>> look(Builds builds, boolean desk) {
        Map<String, Map<Path, Long>> parts = new LinkedHashMap<>();
        builds.parts(desk).forEach((part, sources) -> parts.put(part, Builds.snapshot(sources)));
        return parts;
    }

    /** A look taken once files stop changing, so a save that writes several files is one change. */
    static Map<String, Map<Path, Long>> settled(Builds builds, boolean desk) {
        Map<String, Map<Path, Long>> previous = look(builds, desk);
        for (int tries = 0; tries < 10; tries++) {
            try {
                Thread.sleep(300);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                return previous;
            }
            Map<String, Map<Path, Long>> now = look(builds, desk);
            if (now.equals(previous)) return now;
            previous = now;
        }
        return previous;
    }

    /** The parts that changed between two looks, leaving out files exactly as the server wrote them. */
    static List<String> changed(Workspace workspace, Map<String, Map<Path, Long>> before, Map<String, Map<Path, Long>> after) {
        Set<String> serverWrites = serverWrites(workspace);
        List<String> changed = new ArrayList<>();
        Set<String> parts = new HashSet<>(before.keySet());
        parts.addAll(after.keySet());
        for (String part : parts) {
            Map<Path, Long> old = before.getOrDefault(part, Map.of());
            Map<Path, Long> now = after.getOrDefault(part, Map.of());
            if (old.equals(now)) continue;
            Set<Path> files = new HashSet<>(old.keySet());
            files.addAll(now.keySet());
            boolean byServer = files.stream().filter(file -> !Objects.equals(old.get(file), now.get(file)))
                    .allMatch(file -> serverWrites.contains(hash(file) + "\t" + real(file)));
            if (!byServer) changed.add(part);
        }
        // A removed app is no part any more; the restart for it comes from the changed app list.
        if (!before.keySet().equals(after.keySet()) && changed.isEmpty()) changed.add(Builds.FRAMEWORK);
        return changed;
    }

    private static Set<String> serverWrites(Workspace workspace) {
        Path log = workspace.dataDir().resolve("dev/server-writes.log");
        try {
            return Files.isRegularFile(log) ? new HashSet<>(Files.readAllLines(log).stream()
                    .map(line -> {
                        int tab = line.indexOf('\t');
                        return tab < 0 ? line : line.substring(0, tab) + "\t" + real(Path.of(line.substring(tab + 1)));
                    }).toList()) : Set.of();
        } catch (IOException unreadable) {
            return Set.of();
        }
    }

    private static String hash(Path file) {
        try {
            return Files.isRegularFile(file)
                    ? HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(file))) : "-";
        } catch (Exception unreadable) {
            return "?";
        }
    }

    private static String real(Path file) {
        try {
            return file.toRealPath().toString();
        } catch (IOException missing) {
            Path parent = file.toAbsolutePath().getParent();
            try {
                return parent.toRealPath().resolve(file.getFileName()).toString();
            } catch (IOException gone) {
                return file.toAbsolutePath().normalize().toString();
            }
        }
    }
}
