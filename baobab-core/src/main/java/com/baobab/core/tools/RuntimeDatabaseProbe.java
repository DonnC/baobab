package com.baobab.core.tools;

import java.util.Locale;
import java.util.stream.Collectors;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Set;
import java.util.TreeMap;

/** Offline read-only H2 evidence for local app-install rehearsals, not a migration engine. */
public final class RuntimeDatabaseProbe {
    private static final ObjectMapper JSON = JsonMapper.builderWithJackson2Defaults().build();
    private static final Set<String> VOLATILE = Set.of("spring_session", "spring_session_attributes",
            "oauth2_authorization", "baobab_signing_keys", "baobab_auth_rate_limits",
            "baobab_auth_lock", "databasechangeloglock", "baobab_permission_generation", "baobab_applied_changelog");
    private RuntimeDatabaseProbe() {}

    public static void main(String[] args) throws Exception {
        String url = System.getenv("BAOBAB_PROBE_URL");
        if (url == null || !url.startsWith("jdbc:h2:file:") || url.toUpperCase().contains("INIT=")) {
            throw new IllegalArgumentException("Only offline H2 file databases without INIT are supported.");
        }
        if (args.length != 1 && args.length != 2) throw new IllegalArgumentException("Output path and optional baseline required.");
        Path output = Path.of(args[0]);
        if (Files.exists(output)) throw new IllegalArgumentException("Evidence output already exists.");
        JsonNode baseline = args.length == 2 ? JSON.readTree(Path.of(args[1]).toFile()) : null;
        try (Connection connection = DriverManager.getConnection(url + ";ACCESS_MODE_DATA=r;IFEXISTS=TRUE",
                System.getenv("BAOBAB_PROBE_USER"), System.getenv("BAOBAB_PROBE_PASSWORD"))) {
            connection.setReadOnly(true);
            JSON.writerWithDefaultPrettyPrinter().writeValue(output.toFile(), capture(connection, baseline));
        }
    }

    public static ObjectNode capture(Connection connection, JsonNode baseline) throws Exception {
        ObjectNode root = JSON.createObjectNode();
        ObjectNode tables = root.putObject("tables");
        var metadata = connection.getMetaData();
        try (var found = metadata.getTables(null, null, "%", new String[]{"TABLE", "BASE TABLE"})) {
            while (found.next()) {
                String schema = found.getString("TABLE_SCHEM");
                if ("INFORMATION_SCHEMA".equalsIgnoreCase(schema) || "PG_CATALOG".equalsIgnoreCase(schema)) continue;
                if (!"PUBLIC".equalsIgnoreCase(schema)) throw new SQLException("Non-public H2 schemas require a dedicated snapshot adapter.");
                String name = found.getString("TABLE_NAME");
                if (VOLATILE.contains(name.toLowerCase(Locale.ROOT))) continue;
                String key = schema + "." + name;
                if (baseline != null && !baseline.path("tables").has(key)) continue;
                ObjectNode table = tables.putObject(key);
                ObjectNode columns = table.putObject("columns");
                List<String> names = new ArrayList<>();
                try (var fields = metadata.getColumns(null, schema, name, "%")) {
                    while (fields.next()) {
                        String field = fields.getString("COLUMN_NAME");
                        names.add(field);
                        columns.putObject(field).put("type", fields.getString("TYPE_NAME"))
                                .put("size", fields.getInt("COLUMN_SIZE")).put("nullable", fields.getInt("NULLABLE"));
                    }
                }
                var constraints = new ArrayList<String>();
                try (var keys = metadata.getPrimaryKeys(null, schema, name)) {
                    while (keys.next()) constraints.add("PK:" + keys.getShort("KEY_SEQ") + ":" + keys.getString("COLUMN_NAME"));
                }
                try (var keys = metadata.getImportedKeys(null, schema, name)) {
                    while (keys.next()) constraints.add("FK:" + keys.getString("FKCOLUMN_NAME") + ":"
                            + keys.getString("PKTABLE_NAME") + ":" + keys.getString("PKCOLUMN_NAME") + ":"
                            + keys.getShort("DELETE_RULE") + ":" + keys.getShort("UPDATE_RULE"));
                }
                try (var statement = connection.prepareStatement("SELECT CONSTRAINT_NAME, CONSTRAINT_TYPE FROM INFORMATION_SCHEMA.TABLE_CONSTRAINTS WHERE TABLE_SCHEMA=? AND TABLE_NAME=? ORDER BY CONSTRAINT_NAME")) {
                    statement.setString(1, schema);
                    statement.setString(2, name);
                    try (var keys = statement.executeQuery()) {
                        while (keys.next()) constraints.add(keys.getString(1) + ":" + keys.getString(2));
                    }
                }
                try (var statement = connection.prepareStatement("SELECT cc.CHECK_CLAUSE FROM INFORMATION_SCHEMA.TABLE_CONSTRAINTS tc JOIN INFORMATION_SCHEMA.CHECK_CONSTRAINTS cc ON cc.CONSTRAINT_SCHEMA=tc.CONSTRAINT_SCHEMA AND cc.CONSTRAINT_NAME=tc.CONSTRAINT_NAME WHERE tc.TABLE_SCHEMA=? AND tc.TABLE_NAME=? ORDER BY cc.CONSTRAINT_NAME")) {
                    statement.setString(1, schema);
                    statement.setString(2, name);
                    try (var checks = statement.executeQuery()) {
                        while (checks.next()) constraints.add("CHECK:" + checks.getString(1));
                    }
                }
                try (var indexes = metadata.getIndexInfo(null, schema, name, false, false)) {
                    while (indexes.next()) if (indexes.getString("INDEX_NAME") != null) {
                        constraints.add("INDEX:" + indexes.getString("INDEX_NAME") + ":" + indexes.getString("COLUMN_NAME")
                                + ":" + indexes.getShort("ORDINAL_POSITION") + ":" + indexes.getBoolean("NON_UNIQUE"));
                    }
                }
                constraints.sort(String::compareTo);
                table.set("constraints", JSON.valueToTree(constraints));
                TreeMap<String, Long> counts = new TreeMap<>();
                TreeMap<String, Long> counters = new TreeMap<>();
                boolean naming = "tabNamingSequence".equalsIgnoreCase(name);
                List<String> projected = new ArrayList<>(names);
                if (baseline != null) projected.removeIf(field -> !baseline.path("tables").path(key).path("columns").has(field));
                projected.sort(String::compareTo);
                if (naming) projected.removeIf(field -> "next_value".equalsIgnoreCase(field) || "modified_at".equalsIgnoreCase(field));
                String counterColumn = naming ? names.stream().filter(field -> "next_value".equalsIgnoreCase(field)).findFirst()
                        .orElseThrow(() -> new SQLException("Naming counter column missing.")) : null;
                String selected = projected.stream().map(RuntimeDatabaseProbe::quote).collect(Collectors.joining(","));
                if (naming) selected += "," + quote(counterColumn);
                try (var statement = connection.createStatement(); var rows = statement.executeQuery("SELECT " + selected + " FROM " + quote(schema) + "." + quote(name))) {
                    while (rows.next()) {
                        List<String> values = new ArrayList<>();
                        for (int index = 1; index <= projected.size(); index++) values.add(rows.getString(index));
                        String hash = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(JSON.writeValueAsBytes(values)));
                        counts.merge(hash, 1L, Long::sum);
                        if (naming) {
                            long value = rows.getLong(projected.size() + 1);
                            if (rows.wasNull() || counters.putIfAbsent(hash, value) != null) throw new SQLException("Invalid or duplicate naming scope.");
                        }
                    }
                }
                table.set("rows", JSON.valueToTree(counts));
                if (naming) table.set("counters", JSON.valueToTree(counters));
            }
        }
        if (baseline != null) {
            for (String expected : baseline.path("tables").propertyNames()) if (!tables.has(expected)) throw new SQLException("An existing table disappeared.");
        }
        var sequences = root.putArray("sequences");
        try (var statement = connection.createStatement(); var found = statement.executeQuery(
                "SELECT SEQUENCE_SCHEMA, SEQUENCE_NAME, BASE_VALUE FROM INFORMATION_SCHEMA.SEQUENCES ORDER BY SEQUENCE_SCHEMA, SEQUENCE_NAME")) {
            while (found.next()) {
                var sequence = sequences.addObject().put("schema", found.getString(1)).put("name", found.getString(2));
                Object value = found.getObject(3);
                if (value == null) sequence.putNull("last"); else sequence.put("last", ((Number) value).longValue());
            }
        }
        return root;
    }
    private static String quote(String value) { return "\"" + value.replace("\"", "\"\"") + "\""; }
}
