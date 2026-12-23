package com.baobab.core.workflow;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

/** Every complete workflow file in the docs and the skill publishes as written, since people copy them. */
class WorkflowExamplesTest {
    private static final Pattern JSON_BLOCK = Pattern.compile("```json\\n(.*?)```", Pattern.DOTALL);

    @Test
    void everyCompleteExamplePublishes() throws Exception {
        Path root = Path.of("..").toAbsolutePath().normalize();
        List<String> checked = new ArrayList<>();
        for (Path file : List.of(root.resolve("docs/build/workflows.mdx"), root.resolve(".agents/skills/baobab-workflows/SKILL.md"))) {
            Matcher block = JSON_BLOCK.matcher(Files.readString(file));
            while (block.find()) {
                String json = block.group(1);
                // A fragment shows one part; a complete file names its workflow and has transitions.
                if (!json.contains("\"workflow\"") || !json.contains("\"transitions\"")) continue;
                checked.add(file.getFileName() + ": " + WorkflowDefinitionParser.parse(JsonMapper.builder().build().readTree(json)).name());
            }
        }
        assertThat(checked).isNotEmpty();
    }
}
