package com.baobab.server.config;

import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

/** Every BAOBAB_ variable the settings read is listed in the configuration docs. */
class EnvironmentVariablesDocumentedTest {
    @Test
    void everyVariableInTheSettingsIsDocumented() throws Exception {
        Path root = Files.exists(Path.of("docs")) ? Path.of(".") : Path.of("..");
        String docs = Files.readString(root.resolve("docs/operate/configuration.mdx"));
        for (String file : new String[] {"application.yml", "application-local.yml"}) {
            String settings = Files.readString(root.resolve("baobab-server/src/main/resources/" + file));
            Matcher variables = Pattern.compile("\\$\\{(BAOBAB_[A-Z_]+)").matcher(settings);
            while (variables.find()) assertThat(docs).as(variables.group(1) + " from " + file).contains("`" + variables.group(1) + "`");
        }
    }
}
