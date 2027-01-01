package com.baobab.server.config;

import tools.jackson.core.JacksonException;
import org.springframework.core.env.Environment;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.UUID;
import tools.jackson.databind.json.JsonMapper;

/** Runs before bean creation or any database connection; the load profile never accepts a user database. */
public final class LoadTestSafety {
    private LoadTestSafety() { }
    public static void validate(Environment environment, BaobabDataSourceProperties properties) {
        if (!Arrays.asList(environment.getActiveProfiles()).contains("load-test")) return;
        try {
            String id = environment.getRequiredProperty("baobab.testing.run-id");
            if (!UUID.fromString(id).toString().equals(id)) throw new IllegalArgumentException();
            String url = "jdbc:h2:mem:baobab_load_" + id.replace("-", "") + ";MODE=PostgreSQL;DB_CLOSE_DELAY=-1";
            Path root = Path.of(environment.getRequiredProperty("baobab.testing.run-root")).toAbsolutePath().normalize();
            Path expected = Path.of(".baobab", "test-runs", id).toAbsolutePath().normalize();
            if ((!url.equals(properties.getUrl()) && !ownedPostgres(environment, properties, root, id)) || !root.equals(expected)
                    || !Path.of(environment.getRequiredProperty("baobab.files.root-path")).toAbsolutePath().normalize().equals(root.resolve("files"))
                    || !Path.of(environment.getRequiredProperty("baobab.bootstrap.workspace")).toAbsolutePath().normalize().equals(root.resolve("schema"))
                    || !"127.0.0.1".equals(environment.getProperty("server.address"))
                    || !"false".equals(environment.getProperty("baobab.security.development-actor-auth-enabled"))
                    || !"live".equals(environment.getProperty("baobab.runtime.mode"))
                    || environment.getActiveProfiles().length != 1) throw new IllegalArgumentException();
        } catch (RuntimeException exception) {
            throw new IllegalStateException("Unsafe load-test configuration: require CLI-owned disposable database, isolated files/schema and loopback server");
        }
    }
    private static boolean ownedPostgres(Environment environment, BaobabDataSourceProperties properties, Path root, String id) {
        if (!"postgres".equals(environment.getProperty("baobab.testing.database"))) return false;
        try {
            var marker = JsonMapper.builderWithJackson2Defaults().build().readTree(root.resolve("postgres.json").toFile());
            int port = marker.path("host_port").asInt(0);
            String database = "baobab_load_" + id.replace("-", "");
            return id.equals(marker.path("run_id").asString("")) && marker.path("container_id").asString("").matches("[0-9a-f]{64}")
                    && port > 0 && port <= 65535 && database.equals(marker.path("database").asString(""))
                    && properties.getUrl().equals("jdbc:postgresql://127.0.0.1:" + port + "/" + database)
                    && "baobab_test".equals(properties.getUsername()) && properties.getPassword() != null && !properties.getPassword().isBlank()
                    && "org.postgresql.Driver".equals(properties.getDriverClassName());
        } catch (JacksonException exception) { return false; }
    }
}
