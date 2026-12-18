package com.baobab.cli;

import com.baobab.cli.support.Terminal;
import com.baobab.core.exception.BaobabException;
import picocli.CommandLine;
import picocli.CommandLine.Command;

/** The {@code baobab} command. Each group of subcommands lives in its own class. */
@Command(name = "baobab", mixinStandardHelpOptions = true, versionProvider = BaobabCli.Version.class,
        description = "Start, stop and look after a Baobab workspace.",
        subcommands = {ServerCommands.Up.class, ServerCommands.Down.class, ServerCommands.Status.class,
                ServerCommands.Logs.class, AppCommands.class, DocumentCommands.class, Backups.Backup.class, Backups.Restore.class, DoctorCommand.class})
public final class BaobabCli {

    public static void main(String[] args) {
        // The framework's libraries log through SLF4J; the command has no logger and prints what matters itself.
        System.setProperty("slf4j.internal.verbosity", "ERROR");
        System.exit(run(args));
    }

    static int run(String... args) {
        CommandLine command = new CommandLine(new BaobabCli());
        command.setExecutionExceptionHandler((error, line, parsed) -> {
            // Expected failures say what to do; anything else keeps its stack trace for a bug report.
            if (error instanceof BaobabException || error instanceof java.io.UncheckedIOException) {
                Terminal.error(error.getMessage());
                return 1;
            }
            throw error;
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
