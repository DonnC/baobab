package com.baobab.core.backup;

import com.baobab.core.exception.BaobabConfigurationException;
import com.baobab.core.exception.BaobabValidationException;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;

/**
 * PostgreSQL in a backup: a compressed dump in pg_dump's directory format, written once and in parallel, one job per
 * core (at most {@value #MOST_JOBS}). A restore loads it, also in parallel, into a new database beside the current one
 * and then swaps the two names in one transaction: until that moment the current database is untouched, and afterwards
 * it is kept under another name to go back to. A database account that may not create databases restores in place
 * instead, in one transaction, as a slower but equally safe way.
 */
public final class PostgresBackup {

    public static final int MOST_JOBS = 8;
    public static final String FOLDER = "postgres";

    private PostgresBackup() {
    }

    public static int jobs() {
        return Math.max(1, Math.min(MOST_JOBS, Runtime.getRuntime().availableProcessors()));
    }

    /** Dumps the database into {@code folder}, which must not exist yet. */
    public static void dump(PostgresTools tools, Path folder, Path log) {
        tools.sharing(folder.getParent());
        List<String> arguments = new ArrayList<>(List.of("--dbname=" + tools.address(tools.databaseName()), "--username=" + username(tools),
                "--format=directory", "--jobs=" + jobs(), "--no-owner", "--no-privileges", "--file=" + folder));
        // zstd is smaller and faster than gzip; pg_dump has it from version 16.
        arguments.add(tools.serverMajor() >= 16 ? "--compress=zstd:3" : "--compress=gzip:6");
        tools.run("pg_dump", arguments, log);
    }

    /**
     * Loads the dump where it cannot harm the current data and returns the step that puts it in place, which is short.
     * {@code undo} receives the step that removes what was loaded, should something else in the restore fail.
     */
    public static Runnable stage(PostgresTools tools, BackupDatabase database, Path dump, Path work, List<Runnable> undo, BackupLog log) {
        tools.sharing(dump).sharing(work);
        String current = tools.databaseName();
        String stamp = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMddHHmmss"));
        String loaded = shortened(current, "_restore_" + stamp);
        String kept = shortened(current, "_before_restore_" + stamp);
        try (Connection admin = maintenance(database)) {
            if (!maySwap(admin, current)) return inPlace(tools, dump, work, log);
            createLike(admin, current, loaded);
        } catch (SQLException error) {
            throw new BaobabConfigurationException("Cannot prepare the restore: " + error.getMessage(), error);
        }
        Runnable drop = () -> dropQuietly(database, loaded, log);
        try {
            log.say("Loading the database into " + loaded + " with " + jobs() + " parallel jobs; " + current + " is not touched yet.");
            tools.run("pg_restore", List.of("--dbname=" + tools.address(loaded), "--username=" + username(tools), "--jobs=" + jobs(),
                    "--no-owner", "--no-privileges", "--exit-on-error", dump.toString()), work.resolve("pg_restore.log"));
        } catch (RuntimeException failed) {
            drop.run();
            throw failed;
        }
        undo.add(drop);
        return () -> swap(database, current, loaded, kept, log);
    }

    /** Puts the loaded database in place under the current name, keeping the current one under {@code kept}. */
    private static void swap(BackupDatabase database, String current, String loaded, String kept, BackupLog log) {
        try (Connection admin = maintenance(database)) {
            try (PreparedStatement others = admin.prepareStatement("SELECT COUNT(*) FROM pg_stat_activity WHERE datname = ? AND pid <> pg_backend_pid()")) {
                others.setString(1, current);
                try (ResultSet row = others.executeQuery()) {
                    row.next();
                    if (row.getInt(1) > 0) {
                        throw new BaobabValidationException(row.getInt(1) + " other connection(s) are open to " + current
                                + ". Close them (a database tool, another server) and restore again; nothing was changed.");
                    }
                }
            }
            admin.setAutoCommit(false);
            try (Statement statement = admin.createStatement()) {
                statement.execute("ALTER DATABASE " + quoted(current) + " RENAME TO " + quoted(kept));
                statement.execute("ALTER DATABASE " + quoted(loaded) + " RENAME TO " + quoted(current));
                admin.commit();
            } catch (SQLException failed) {
                admin.rollback();
                throw failed;
            }
        } catch (SQLException error) {
            throw new BaobabConfigurationException("Putting the restored database in place failed, so nothing was changed: " + error.getMessage(), error);
        }
        log.say("The database as it was before the restore is kept as " + kept + ". Drop it when you no longer need it: DROP DATABASE "
                + quoted(kept) + ";");
    }

    /** Replaces the tables in the current database in one transaction, for an account that may not create databases. */
    private static Runnable inPlace(PostgresTools tools, Path dump, Path work, BackupLog log) {
        log.warn("This database account may not create databases, so the restore replaces the tables in place, in one transaction "
                + "and without parallel jobs. Allow it CREATEDB for faster restores that keep the old database.");
        String address = tools.address(tools.databaseName());
        // The public schema is dropped and made empty here; the dump's own entry for it is left out, since pg_dump
        // writes it as a comment only, or as a CREATE that would then fail.
        Path list = work.resolve("restore.list");
        try {
            Files.writeString(list, tools.read("pg_restore", List.of("--list", dump.toString())).lines()
                    .map(line -> line.matches("^\\d+; .*\\bSCHEMA - public\\b.*") ? ";" + line : line)
                    .collect(Collectors.joining("\n", "", "\n")));
        } catch (IOException error) {
            throw new UncheckedIOException(error);
        }
        List<String> psql = List.of(address, "--username=" + username(tools), "--set=ON_ERROR_STOP=1", "--single-transaction",
                "--quiet", "--command=DROP SCHEMA IF EXISTS public CASCADE", "--command=CREATE SCHEMA public", "--file=-");
        return () -> tools.pipe("pg_restore", List.of("--file=-", "--no-owner", "--no-privileges", "--use-list=" + list, dump.toString()), "psql", psql, work.resolve("psql.log"));
    }

    private static boolean maySwap(Connection admin, String current) throws SQLException {
        try (PreparedStatement query = admin.prepareStatement("""
                SELECT (r.rolsuper OR r.rolcreatedb) AND (r.rolsuper OR d.datdba = r.oid)
                FROM pg_roles r, pg_database d WHERE r.rolname = current_user AND d.datname = ?""")) {
            query.setString(1, current);
            try (ResultSet row = query.executeQuery()) {
                return row.next() && row.getBoolean(1);
            }
        }
    }

    private static void createLike(Connection admin, String current, String loaded) throws SQLException {
        String encoding, collate, ctype;
        try (PreparedStatement query = admin.prepareStatement("SELECT pg_encoding_to_char(encoding), datcollate, datctype FROM pg_database WHERE datname = ?")) {
            query.setString(1, current);
            try (ResultSet row = query.executeQuery()) {
                row.next();
                encoding = row.getString(1);
                collate = row.getString(2);
                ctype = row.getString(3);
            }
        }
        try (Statement statement = admin.createStatement()) {
            statement.execute("CREATE DATABASE " + quoted(loaded) + " TEMPLATE template0 ENCODING " + literal(encoding)
                    + " LC_COLLATE " + literal(collate) + " LC_CTYPE " + literal(ctype));
        }
    }

    private static void dropQuietly(BackupDatabase database, String name, BackupLog log) {
        try (Connection admin = maintenance(database); Statement statement = admin.createStatement()) {
            statement.execute("DROP DATABASE IF EXISTS " + quoted(name));
        } catch (SQLException leftOver) {
            log.warn("Could not remove the half-loaded database " + name + ": drop it yourself. " + leftOver.getMessage());
        }
    }

    /** A connection to the server's {@code postgres} database, from which databases are created and renamed. */
    private static Connection maintenance(BackupDatabase database) throws SQLException {
        String url = database.url().replaceFirst("^(jdbc:postgresql://[^/?]+)/[^?]*", "$1/postgres");
        return DriverManager.getConnection(url, database.username(), database.password());
    }

    private static String username(PostgresTools tools) {
        return tools.username();
    }

    /** PostgreSQL names are at most 63 bytes: shorten the base so the suffix always fits. */
    static String shortened(String base, String suffix) {
        return base.substring(0, Math.min(base.length(), 63 - suffix.length())) + suffix;
    }

    private static String quoted(String name) {
        return "\"" + name.replace("\"", "\"\"") + "\"";
    }

    private static String literal(String value) {
        return "'" + value.replace("'", "''") + "'";
    }
}
