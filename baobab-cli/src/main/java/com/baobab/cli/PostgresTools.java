package com.baobab.cli;

import com.baobab.cli.support.Shell;
import com.baobab.core.exception.BaobabConfigurationException;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Runs pg_dump, pg_restore and psql for a database. The host's tools are used when they are at least the server's
 * version, as pg_dump requires. Otherwise, when Docker (or OrbStack) is running, the same tool runs in a throwaway
 * official {@code postgres} container of the server's version, so a database in a container, on another server or
 * with no client tools on this machine is still backed up. The password reaches the tools only through PGPASSWORD.
 */
final class PostgresTools {

    private static final Pattern VERSION = Pattern.compile("(\\d+)(?:\\.\\d+)?");

    private final Database database;
    private final int serverMajor;
    private final List<String> prefix;
    private final Set<Path> mounts = new LinkedHashSet<>();
    private final boolean inContainer;

    private PostgresTools(Database database, int serverMajor, List<String> prefix, boolean inContainer) {
        this.database = database;
        this.serverMajor = serverMajor;
        this.prefix = prefix;
        this.inContainer = inContainer;
    }

    /** Picks the host's tools or a container for this database's server; says how to fix it when neither will do. */
    static PostgresTools of(Database database) {
        int major = serverMajor(database);
        Optional<Path> host = Shell.find("pg_dump").filter(dump -> clientMajor(dump) >= major
                && Shell.find("pg_restore").isPresent() && Shell.find("psql").isPresent());
        if (host.isPresent()) return new PostgresTools(database, major, List.of(), false);
        if (dockerRunning()) {
            List<String> command = new ArrayList<>(List.of("docker", "run", "--rm", "-i", "-e", "PGPASSWORD"));
            if (!Shell.isWindows() && isLinux()) {
                // On Linux the container shares the host's network, so localhost is the host, and writes as this user.
                command.addAll(List.of("--network", "host", "--user", Shell.output("id", "-u").strip() + ":" + Shell.output("id", "-g").strip()));
            }
            return new PostgresTools(database, major, command, true);
        }
        String found = Shell.find("pg_dump").map(dump -> " The pg_dump here is version " + clientMajor(dump) + ".").orElse("");
        throw new BaobabConfigurationException("Backing up PostgreSQL " + major + " needs its client tools (pg_dump, pg_restore and psql) version "
                + major + " or newer." + found + " Install them, or start Docker (or OrbStack) so Baobab runs them in a postgres:" + major + " container.");
    }

    String username() {
        return database.username();
    }

    int serverMajor() {
        return serverMajor;
    }

    /** True when the tools run in a container; their files are then shared with it by path. */
    boolean inContainer() {
        return inContainer;
    }

    /** Shares {@code folder} with the container at the same path, so the tools read and write it as on the host. */
    PostgresTools sharing(Path folder) {
        mounts.add(folder.toAbsolutePath().normalize());
        return this;
    }

    /** The libpq address of {@code databaseName} on this server; the container reaches a host database by its host name. */
    String address(String databaseName) {
        String url = database.url().substring("jdbc:".length());
        Matcher matcher = Pattern.compile("^postgresql://([^/?]+)(/[^?]*)?(\\?.*)?$").matcher(url);
        if (!matcher.matches()) throw new BaobabConfigurationException("Cannot read the database address " + url.replaceAll("password=[^&]*", "password=***"));
        String host = matcher.group(1);
        if (inContainer && !isLinux()) host = host.replaceFirst("^(localhost|127\\.0\\.0\\.1|\\[::1])(?=:|$)", "host.docker.internal");
        return "postgresql://" + host + "/" + databaseName;
    }

    /** The database the settings point at. */
    String databaseName() {
        Matcher matcher = Pattern.compile("^jdbc:postgresql://[^/?]+/([^?]+)").matcher(database.url());
        if (!matcher.find()) throw new BaobabConfigurationException("The database address names no database: set it in the database URL.");
        return matcher.group(1);
    }

    /** The command for {@code tool} with its arguments, ready to start with {@link #start}. */
    List<String> command(String tool, List<String> arguments) {
        List<String> command = new ArrayList<>(prefix);
        if (inContainer) {
            for (Path mount : mounts) command.addAll(List.of("-v", mount + ":" + mount));
            command.add("postgres:" + serverMajor + "-alpine");
        } else {
            tool = Shell.require(tool, "Install the PostgreSQL client tools.").toString();
        }
        command.add(tool);
        command.addAll(arguments);
        return command;
    }

    ProcessBuilder builder(String tool, List<String> arguments) {
        ProcessBuilder builder = new ProcessBuilder(command(tool, arguments));
        builder.environment().put("PGPASSWORD", database.password());
        return builder;
    }

    /** Runs {@code tool} to the end; its output is kept only to explain a failure. */
    void run(String tool, List<String> arguments, Path log) {
        ProcessBuilder builder = builder(tool, arguments).redirectErrorStream(true).redirectOutput(log.toFile());
        finish(tool, log, () -> List.of(builder.start()));
    }

    /** What {@code tool} prints, such as pg_restore's list of what a dump holds. */
    String read(String tool, List<String> arguments) {
        try {
            Process process = builder(tool, arguments).redirectErrorStream(true).start();
            String text = new String(process.getInputStream().readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
            if (process.waitFor() != 0) throw new BaobabConfigurationException(tool + " failed: " + text.strip());
            return text;
        } catch (IOException error) {
            throw new BaobabConfigurationException("Cannot run " + tool + ": " + error.getMessage(), error);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new BaobabConfigurationException("Stopped while running " + tool + ".");
        }
    }

    /** Runs {@code first} piped into {@code second}, such as pg_restore into psql. */
    void pipe(String first, List<String> firstArguments, String second, List<String> secondArguments, Path log) {
        ProcessBuilder from = builder(first, firstArguments).redirectError(ProcessBuilder.Redirect.appendTo(log.toFile()));
        ProcessBuilder to = builder(second, secondArguments).redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.appendTo(log.toFile()));
        finish(first + " | " + second, log, () -> ProcessBuilder.startPipeline(List.of(from, to)));
    }

    private interface Starter {
        List<Process> start() throws IOException;
    }

    private static void finish(String tool, Path log, Starter starter) {
        try {
            Files.createDirectories(log.getParent());
            if (!Files.exists(log)) Files.createFile(log);
            for (Process process : starter.start()) {
                if (process.waitFor() != 0) throw new BaobabConfigurationException(tool + " failed: " + String.join("\n", Shell.tail(log, 8)));
            }
        } catch (IOException error) {
            throw new BaobabConfigurationException("Cannot run " + tool + ": " + error.getMessage(), error);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new BaobabConfigurationException("Stopped while running " + tool + ".");
        } finally {
            log.toFile().delete();
        }
    }

    /** The size of this database in bytes, as PostgreSQL counts it. */
    static long size(Database database) {
        return number(database, "SELECT pg_database_size(current_database())");
    }

    private static int serverMajor(Database database) {
        return (int) (number(database, "SHOW server_version_num") / 10000);
    }

    private static long number(Database database, String query) {
        try (Connection connection = database.connect(); Statement statement = connection.createStatement(); ResultSet row = statement.executeQuery(query)) {
            row.next();
            return Long.parseLong(row.getString(1).trim());
        } catch (SQLException error) {
            throw new BaobabConfigurationException("Cannot read the database: " + error.getMessage(), error);
        }
    }

    private static int clientMajor(Path tool) {
        Matcher matcher = VERSION.matcher(Shell.output(tool.getFileName().toString(), "--version").replaceFirst("^\\D+", ""));
        return matcher.find() ? Integer.parseInt(matcher.group(1)) : 0;
    }

    private static boolean dockerRunning() {
        if (Shell.find("docker").isEmpty()) return false;
        try {
            Process info = new ProcessBuilder("docker", "info", "--format", "{{.ServerVersion}}").redirectErrorStream(true)
                    .redirectOutput(ProcessBuilder.Redirect.DISCARD).start();
            return info.waitFor() == 0;
        } catch (IOException unavailable) {
            return false;
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    private static boolean isLinux() {
        return System.getProperty("os.name", "").toLowerCase(java.util.Locale.ROOT).contains("linux");
    }
}
