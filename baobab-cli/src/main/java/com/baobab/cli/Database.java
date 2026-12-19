package com.baobab.cli;

import com.baobab.core.exception.BaobabConfigurationException;
import org.yaml.snakeyaml.Yaml;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.Map;

/**
 * The database the local server uses: {@code BAOBAB_DATASOURCE_URL}, {@code _USERNAME} and {@code _PASSWORD} when set,
 * as for the server, otherwise the settings of its {@code local} profile.
 */
record Database(String url, String username, String password) {

    static Database of(Workspace workspace) {
        return of(workspace, System.getenv());
    }

    static Database of(Workspace workspace, Map<String, String> environment) {
        String url = environment.get("BAOBAB_DATASOURCE_URL");
        if (url != null && !url.isBlank()) {
            return new Database(absolute(workspace, url), environment.getOrDefault("BAOBAB_DATASOURCE_USERNAME", ""),
                    environment.getOrDefault("BAOBAB_DATASOURCE_PASSWORD", ""));
        }
        // A clone reads the server's local settings from source; a project from inside the runtime's server.
        Path settings = workspace.isProject() ? workspace.serverJar() : workspace.root().resolve("baobab-server/src/main/resources/application-local.yml");
        if (settings == null) throw new BaobabConfigurationException("The project's Baobab runtime has no server. Delete it from " + Project.runtimes() + " to download it again.");
        try (java.util.zip.ZipFile jar = workspace.isProject() ? new java.util.zip.ZipFile(settings.toFile()) : null;
             InputStream in = jar != null ? jar.getInputStream(jar.getEntry("BOOT-INF/classes/application-local.yml")) : Files.newInputStream(settings)) {
            Map<String, Object> datasource = section(section(new Yaml().load(in), "baobab"), "datasource");
            Object configured = datasource.get("url");
            if (configured == null) throw new BaobabConfigurationException("No baobab.datasource.url in " + settings);
            return new Database(absolute(workspace, configured.toString()), String.valueOf(datasource.getOrDefault("username", "")),
                    String.valueOf(datasource.getOrDefault("password", "")));
        } catch (IOException error) {
            throw new BaobabConfigurationException("Cannot read the database settings in " + settings + ": " + error.getMessage(), error);
        }
    }

    boolean isH2() {
        return url.startsWith("jdbc:h2:file:");
    }

    boolean isPostgres() {
        return url.startsWith("jdbc:postgresql://");
    }

    /** A connection to the database, which must already exist. */
    Connection connect() {
        if (!isH2() && !isPostgres()) {
            throw new BaobabConfigurationException("Only H2 files and PostgreSQL are supported, not " + url.replaceAll("password=[^;&]*", "password=***"));
        }
        try {
            return DriverManager.getConnection(isH2() ? url + ";IFEXISTS=TRUE" : url, username, password);
        } catch (SQLException error) {
            throw new BaobabConfigurationException("Cannot open the database: " + error.getMessage(), error);
        }
    }

    /** The H2 database file, such as {@code .baobab/local-db/baobab.mv.db}. */
    Path h2File() {
        return Path.of(url.substring("jdbc:h2:file:".length()).split(";", 2)[0] + ".mv.db");
    }

    /** H2 paths in the settings are relative to the workspace, where the server runs. */
    private static String absolute(Workspace workspace, String url) {
        if (!url.startsWith("jdbc:h2:file:")) return url;
        String rest = url.substring("jdbc:h2:file:".length());
        String path = rest.split(";", 2)[0];
        String options = rest.contains(";") ? rest.substring(rest.indexOf(';')) : "";
        Path file = Path.of(path);
        return "jdbc:h2:file:" + (file.isAbsolute() ? file : workspace.root().resolve(file).normalize()) + options;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> section(Object parent, String key) {
        Object value = parent instanceof Map<?, ?> map ? map.get(key) : null;
        return value instanceof Map<?, ?> map ? (Map<String, Object>) map : Map.of();
    }

    @Override
    public String toString() {
        return "Database[" + url + "]";
    }
}
