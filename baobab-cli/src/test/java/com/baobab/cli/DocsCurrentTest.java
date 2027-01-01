package com.baobab.cli;

import java.io.UncheckedIOException;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import picocli.CommandLine;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/** A command or an entry point of {@code Baobab} that no skill mentions is invisible to agents, so it fails here. */
class DocsCurrentTest {

    private static Path root;
    private static String skills;

    @BeforeAll
    static void readSkills() throws IOException {
        root = Workspace.find(Path.of("")).root();
        try (Stream<Path> files = Files.walk(root.resolve(".agents/skills"))) {
            skills = files.filter(file -> file.toString().endsWith(".md")).sorted().map(DocsCurrentTest::read).collect(Collectors.joining("\n"));
        }
    }

    @Test
    void skillsMentionEveryCommand() {
        List<String> missing = new ArrayList<>();
        for (Map.Entry<String, CommandLine> command : new CommandLine(new BaobabCli()).getSubcommands().entrySet()) {
            if (command.getValue().getCommandSpec().usageMessage().hidden() || command.getKey().equals("help")) continue;
            if (!Pattern.compile("baobab " + Pattern.quote(command.getKey()) + "\\b").matcher(skills).find()) missing.add(command.getKey());
            for (String sub : command.getValue().getSubcommands().keySet()) {
                if (sub.equals("help")) continue;
                if (!Pattern.compile("\\b" + Pattern.quote(command.getKey() + " " + sub) + "\\b").matcher(skills).find()) missing.add(command.getKey() + " " + sub);
            }
        }
        assertThat(missing).as("Describe these commands in .agents/skills/baobab-cli/SKILL.md").isEmpty();
    }

    @Test
    void skillsMentionEveryEntryPointOfBaobab() {
        String facade = read(root.resolve("baobab-core/src/main/java/com/baobab/core/Baobab.java"));
        List<String> missing = new ArrayList<>();
        Matcher method = Pattern.compile("public static (?:<[^>]+> )?[\\w.<>?, ]+ (\\w+)\\(").matcher(facade);
        while (method.find()) if (!skills.contains("Baobab." + method.group(1) + "(") && !missing.contains(method.group(1))) missing.add(method.group(1));
        assertThat(missing).as("Describe these methods of Baobab in the skill they belong to").isEmpty();
    }

    private static String read(Path file) {
        try {
            return Files.readString(file);
        } catch (IOException error) {
            throw new UncheckedIOException(error);
        }
    }
}
