package com.baobab.core.backup;

import com.baobab.core.exception.BaobabConfigurationException;
import com.baobab.core.exception.BaobabValidationException;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.stream.Stream;

/**
 * The local H2 database in a backup: a gzip-compressed SQL script, written by H2 itself ({@code SCRIPT}). The server
 * writes it through its own connection while it runs; the command line opens the file with the server stopped. A
 * restore loads it into a new file beside the current one, then puts it in place with a rename, so a failure leaves
 * the current file as it was.
 */
public final class H2Backup {

    public static final String FILE = "h2.sql.gz";

    private H2Backup() {
    }

    /** Writes the database {@code connection} is open to into {@code file}. */
    public static void dump(Connection connection, Path file) {
        try (Statement statement = connection.createStatement()) {
            statement.execute("SCRIPT TO " + literal(file.toAbsolutePath().toString()) + " COMPRESSION GZIP");
        } catch (SQLException error) {
            throw new BaobabConfigurationException("Reading the local database failed: " + error.getMessage(), error);
        }
    }

    public static void dump(BackupDatabase database, Path file) {
        try (Connection connection = database.connect()) {
            dump(connection, file);
        } catch (SQLException error) {
            throw new BaobabConfigurationException("Reading the local database failed: " + error.getMessage(), error);
        }
    }

    /** Loads the script into a new file and returns the rename that puts it in place. */
    public static Runnable stage(BackupDatabase database, Path script, Path work) throws IOException {
        Path target = database.h2File();
        if (target == null) throw new com.baobab.core.exception.BaobabConfigurationException("Only an H2 database kept in a file can be restored.");
        Files.createDirectories(target.getParent());
        // Beside the current file, so that putting it in place is a rename.
        Path staged = target.resolveSibling("restoring-" + work.getFileName());
        String options = database.url().contains(";") ? database.url().substring(database.url().indexOf(';')) : "";
        try (Connection connection = DriverManager.getConnection("jdbc:h2:file:" + staged + options, database.username(), database.password());
             Statement statement = connection.createStatement()) {
            statement.execute("RUNSCRIPT FROM " + literal(script.toAbsolutePath().toString()) + " COMPRESSION GZIP");
        } catch (SQLException error) {
            clean(staged);
            throw new BaobabValidationException("The backup's database could not be loaded: " + error.getMessage());
        }
        Path loaded = Path.of(staged + ".mv.db");
        return () -> {
            try {
                if (Files.exists(target)) Files.move(target, work.resolve("replaced.mv.db"));
                Files.move(loaded, target, StandardCopyOption.ATOMIC_MOVE);
                clean(staged);
            } catch (IOException error) {
                throw new UncheckedIOException(error);
            }
        };
    }

    private static String literal(String value) {
        return "'" + value.replace("'", "''") + "'";
    }

    /** Removes the files H2 made for a staged database, such as its trace file. */
    private static void clean(Path staged) {
        try (Stream<Path> files = Files.list(staged.getParent())) {
            for (Path file : files.filter(f -> f.getFileName().toString().startsWith(staged.getFileName() + ".")).toList()) Files.deleteIfExists(file);
        } catch (IOException ignored) {
            // Only leftovers; the restore itself is decided.
        }
    }
}
