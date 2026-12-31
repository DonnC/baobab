package com.baobab.server.persistence;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A list read with a fixed large number, such as {@code getList(type, filters, 500, 0)}, reads the first 500 and says
 * nothing about the rest. Framework code that means "all of them" pages with {@code BaobabPages} or
 * {@code Baobab.batches()}; a fixed number stays only where it's a limit the code states, refuses or shows. A new one
 * fails here until it is paged or added below with its reason.
 */
class CappedReadsTest {

    /** file name + the number: each is a stated limit, not a hope that there are fewer. */
    private static final Set<String> STATED = Set.of(
            "SystemTools.java:100",     // the assistant names the first 100 apps; installed_apps_count gives the total
            "WorkflowSetup.java:100",   // retires older versions 100 at a time until none are left
            "WorkflowStore.java:2000"); // a record's history shows its first 2,000 decisions

    private static final Pattern CAPPED = Pattern.compile("getList\\((?:[^;])*?,\\s*(\\d{3,})\\s*,\\s*0\\s*[,)]", Pattern.DOTALL);

    @Test
    void noNewReadQuietlyStopsAtAFixedNumber() throws IOException {
        List<String> found = new ArrayList<>();
        for (Path root : List.of(Path.of("src/main/java"), Path.of("../baobab-core/src/main/java"))) {
            try (Stream<Path> files = Files.walk(root)) {
                for (Path file : files.filter(path -> path.toString().endsWith(".java")).toList()) {
                    String source = Files.readString(file);
                    Matcher matcher = CAPPED.matcher(source);
                    while (matcher.find()) {
                        if (matcher.group().indexOf("getList(", 1) > 0) continue;
                        String key = file.getFileName() + ":" + matcher.group(1);
                        if (!STATED.contains(key)) found.add(key + " (line " + (source.substring(0, matcher.start()).split("\n", -1).length) + ")");
                    }
                }
            }
        }
        assertThat(found).as("reads that stop at a fixed number: page them with BaobabPages, or state the limit here").isEmpty();
    }
}
