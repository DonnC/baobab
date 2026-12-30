package com.baobab.cli;

import com.baobab.core.exception.BaobabConfigurationException;
import com.baobab.core.exception.BaobabValidationException;
import org.h2.tools.RunScript;
import org.h2.tools.Script;

import java.io.IOException;
import java.io.InputStreamReader;
import java.io.Reader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.stream.Stream;
import java.util.zip.GZIPInputStream;

/**
 * The local H2 database in a backup: a gzip-compressed SQL script. A restore loads it into a new file beside the
 * current one, then puts it in place with a rename, so a failure leaves the current file as it was.
 */
final class H2Backup {

    static final String FILE = "h2.sql.gz";

    private H2Backup() {
    }

    static void dump(Database database, Path file) {
        try {
            Script.process(database.url() + ";IFEXISTS=TRUE", database.username(), database.password(), file.toString(), "", "COMPRESSION GZIP");
        } catch (SQLException error) {
            throw new BaobabConfigurationException("Reading the local database failed: " + error.getMessage(), error);
        }
    }

    /** Loads the script into a new file and returns the rename that puts it in place. */
    static Runnable stage(Database database, Path script, Path work) throws IOException {
        Path target = database.h2File();
        Files.createDirectories(target.getParent());
        // Beside the current file, so that putting it in place is a rename.
        Path staged = target.resolveSibling("restoring-" + work.getFileName());
        String options = database.url().contains(";") ? database.url().substring(database.url().indexOf(';')) : "";
        try (Connection connection = DriverManager.getConnection("jdbc:h2:file:" + staged + options, database.username(), database.password());
             Reader reader = new InputStreamReader(new GZIPInputStream(Files.newInputStream(script)), StandardCharsets.UTF_8)) {
            RunScript.execute(connection, reader);
        } catch (SQLException | IOException error) {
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

    /** Removes the files H2 made for a staged database, such as its trace file. */
    private static void clean(Path staged) {
        try (Stream<Path> files = Files.list(staged.getParent())) {
            for (Path file : files.filter(f -> f.getFileName().toString().startsWith(staged.getFileName() + ".")).toList()) Files.deleteIfExists(file);
        } catch (IOException ignored) {
            // Only leftovers; the restore itself is decided.
        }
    }
}
