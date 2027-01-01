package com.baobab.cli;

import com.baobab.cli.support.Terminal;
import com.baobab.core.exception.BaobabException;
import java.io.UncheckedIOException;
import picocli.AutoComplete;
import picocli.CommandLine;
import picocli.CommandLine.Command;
import picocli.CommandLine.HelpCommand;
import picocli.CommandLine.Option;
import picocli.CommandLine.ScopeType;

import java.util.List;

/** The {@code baobab} command. Each group of subcommands lives in its own class. */
@Command(name = "baobab", mixinStandardHelpOptions = true, scope = ScopeType.INHERIT, versionProvider = BaobabCli.Version.class,
        description = "Start, stop and look after a Baobab workspace.", usageHelpAutoWidth = true,
        footer = {"", "Run `baobab help COMMAND` for a command's options.", "Tab completion: source <(baobab generate-completion)"},
        subcommands = {ServerCommands.Up.class, ServerCommands.Build.class, ServerCommands.Down.class, ServerCommands.Status.class,
                LogsCommand.class, AppCommands.class, PortalCommands.class, DocumentCommands.class, BotCommands.class, Backups.Backup.class, Backups.Restore.class,
                UpgradeCommand.class, DoctorCommand.class, HelpCommand.class, AutoComplete.GenerateCompletion.class})
public final class BaobabCli {

    @Option(names = "--debug", scope = ScopeType.INHERIT, description = "Show the full error when a command fails.")
    boolean debug;

    public static void main(String[] args) {
        // The framework's libraries log through SLF4J; the command has no logger and prints what matters itself.
        System.setProperty("slf4j.internal.verbosity", "ERROR");
        try {
            // A project that pins another Baobab version runs that version's command.
            Integer handedOver = Project.handOver(args);
            if (handedOver != null) System.exit(handedOver);
        } catch (BaobabException failed) {
            Terminal.error(failed.getMessage());
            System.exit(1);
        }
        System.exit(run(args));
    }

    static int run(String... args) {
        CommandLine command = new CommandLine(new BaobabCli()).setCaseInsensitiveEnumValuesAllowed(true).setAbbreviatedOptionsAllowed(false);
        // The completion command is for shells, not people: keep it out of the command list.
        command.getSubcommands().get("generate-completion").getCommandSpec().usageMessage().hidden(true);
        Terminal.use(command);
        command.setExecutionExceptionHandler((error, line, parsed) -> {
            boolean debug = List.of(args).contains("--debug");
            if (debug) error.printStackTrace(line.getErr());
            // Expected failures say what to do; anything else is a bug, reported with --debug.
            if (error instanceof BaobabException || error instanceof UncheckedIOException) {
                Terminal.error(error.getMessage());
            } else if (!debug) {
                Terminal.error(error + ". Run the command again with --debug for the details, and report it.");
            }
            return 1;
        });
        return command.execute(args);
    }

    static final class Version implements CommandLine.IVersionProvider {
        @Override
        public String[] getVersion() {
            String version = BaobabCli.class.getPackage().getImplementationVersion();
            return new String[]{"baobab " + (version == null ? "(development)" : version)};
        }
    }
}
