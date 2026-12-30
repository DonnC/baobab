package com.baobab.core.backup;

import com.baobab.core.exception.BaobabConfigurationException;

import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;

/** The database a backup reads or a restore replaces: a local H2 file or PostgreSQL. */
public record BackupDatabase(String url, String username, String password) {

    public BackupDatabase {
        username = username == null ? "" : username;
        password = password == null ? "" : password;
    }

    public boolean isH2() {
        return url != null && url.startsWith("jdbc:h2:");
    }

    /** An H2 database kept in a file, which a restore can replace; an in-memory one can only be backed up. */
    public boolean isH2File() {
        return url != null && url.startsWith("jdbc:h2:file:");
    }

    public boolean isPostgres() {
        return url != null && url.startsWith("jdbc:postgresql://");
    }

    /** A connection to the database, which must already exist. */
    public Connection connect() {
        if (!isH2() && !isPostgres()) {
            throw new BaobabConfigurationException("Only H2 files and PostgreSQL can be backed up, not " + url.replaceAll("password=[^;&]*", "password=***"));
        }
        try {
            return DriverManager.getConnection(isH2File() ? url + ";IFEXISTS=TRUE" : url, username, password);
        } catch (SQLException error) {
            throw new BaobabConfigurationException("Cannot open the database: " + error.getMessage(), error);
        }
    }

    /** The H2 database file, such as {@code .baobab/local-db/baobab.mv.db}, or null for one in memory. */
    public Path h2File() {
        if (!isH2File()) return null;
        return Path.of(url.substring("jdbc:h2:file:".length()).split(";", 2)[0] + ".mv.db");
    }
}
