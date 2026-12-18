package com.baobab.cli;

import org.junit.jupiter.api.Test;
import picocli.CommandLine;
import picocli.CommandLine.Model.CommandSpec;

import java.io.PrintWriter;
import java.io.StringWriter;

import static org.assertj.core.api.Assertions.assertThat;

/** The command tree as picocli builds it: names, typed options, help and shared options. */
class CommandLineTest {

    @Test
    void everyAgreedCommandIsThere() {
        CommandLine root = new CommandLine(new BaobabCli());
        assertThat(root.getSubcommands()).containsKeys("up", "down", "status", "logs", "doctor", "app", "document", "backup", "restore", "help");
        assertThat(root.getSubcommands().get("app").getSubcommands()).containsOnlyKeys("list", "create", "install", "uninstall", "export-data");
        assertThat(root.getSubcommands().get("document").getSubcommands()).containsOnlyKeys("export", "import", "check");
    }

    @Test
    void aWrongChoiceIsAUsageErrorNamingTheChoices() {
        StringWriter err = new StringWriter();
        CommandLine root = new CommandLine(new BaobabCli()).setCaseInsensitiveEnumValuesAllowed(true);
        root.setErr(new PrintWriter(err));
        assertThat(root.execute("app", "export-data", "task", "--kind", "nope")).isEqualTo(2);
        assertThat(err.toString()).contains("expected one of [sample, seed]");
    }

    @Test
    void errorsGoToTheCommandLinesOwnStream() {
        StringWriter out = new StringWriter();
        StringWriter err = new StringWriter();
        CommandLine root = new CommandLine(new BaobabCli());
        root.setOut(new PrintWriter(out));
        root.setErr(new PrintWriter(err));
        com.baobab.cli.support.Terminal.use(root);
        root.setExecutionExceptionHandler((error, line, parsed) -> {
            com.baobab.cli.support.Terminal.error(error.getMessage());
            return 1;
        });
        assertThat(root.execute("document", "import", "no-such-layout.json")).isEqualTo(1);
        assertThat(err.toString()).isEqualTo("Error: There is no file no-such-layout.json" + System.lineSeparator());
        assertThat(out.toString()).isEmpty();
    }

    @Test
    void commandsThatTalkToBaobabShareTheirOptions() {
        CommandSpec root = new CommandLine(new BaobabCli()).getCommandSpec();
        for (String[] path : new String[][]{{"document", "export"}, {"document", "import"}, {"document", "check"}, {"app", "export-data"}}) {
            CommandSpec spec = root.subcommands().get(path[0]).getSubcommands().get(path[1]).getCommandSpec();
            assertThat(spec.findOption("--url")).as(String.join(" ", path)).isNotNull();
            assertThat(spec.findOption("--tenant")).isNotNull();
            assertThat(spec.findOption("--debug")).isNotNull();
        }
    }
}
