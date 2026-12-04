package com.baobab.core.tools;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Removes everything an uninstalled app left in the database and the files folder, so installing it again starts
 * clean. Runs offline against a stopped Baobab, on H2 or PostgreSQL. The caller takes a backup first unless told not to.
 *
 * <p>The plan names the app's id, package, document types, tables and changesets, all read from the app's own
 * files. Rows in shared framework tables are removed only when they belong to those document types or that module.
 *
 * <pre>BAOBAB_PURGE_URL, BAOBAB_PURGE_USER, BAOBAB_PURGE_PASSWORD  java ... AppDataPurge plan.json report.json</pre>
 */
public final class AppDataPurge {
    private static final ObjectMapper JSON = new ObjectMapper();

    /** Shared framework tables and the column that names the document a row belongs to. */
    private static final Map<String, String> BY_DOCUMENT = Map.ofEntries(
            Map.entry("tabversion", "ref_type"), Map.entry("tabcomment", "reference_type"),
            Map.entry("tabworkflowaction", "reference_type"), Map.entry("tabexceptionlog", "reference_type"),
            Map.entry("tabclientscript", "document_type"), Map.entry("tabrolepermission", "document_type"),
            Map.entry("tabnamingsequence", "resource_name"), Map.entry("baobab_automation_inbox", "reference_type"));
    /** Automation tables keyed by run, cleared for runs about the app's documents. */
    private static final List<String> RUN_CHILDREN = List.of("baobab_automation_attempt", "baobab_automation_journal",
            "baobab_automation_receipt", "baobab_automation_event", "baobab_automation_late", "baobab_automation_delivery",
            "baobab_automation_evidence");

    private AppDataPurge() {}

    public record Changelog(String file, List<String> ids) {}

    public record Plan(String appId, String packageName, List<String> documents, List<String> tables, List<Changelog> changelogs,
                       Path filesRoot) {
        static Plan read(JsonNode node) {
            var changelogs = new ArrayList<Changelog>();
            node.path("changelogs").forEach(c -> changelogs.add(new Changelog(c.path("file").asText(), strings(c.path("ids")))));
            String files = node.path("filesRoot").asText("");
            return new Plan(node.path("appId").asText(), node.path("packageName").asText(""), strings(node.path("documents")),
                    strings(node.path("tables")), changelogs, files.isBlank() ? null : Path.of(files));
        }

        private static List<String> strings(JsonNode array) {
            var values = new ArrayList<String>();
            array.forEach(value -> values.add(value.asText()));
            return values;
        }
    }

    public static void main(String[] args) throws Exception {
        if (args.length != 2) throw new IllegalArgumentException("Plan and report paths required.");
        Path report = Path.of(args[1]);
        if (Files.exists(report)) throw new IllegalArgumentException("Report already exists.");
        String url = System.getenv("BAOBAB_PURGE_URL");
        if (url == null || !(url.startsWith("jdbc:h2:file:") || url.startsWith("jdbc:postgresql:")) || url.toUpperCase(Locale.ROOT).contains("INIT="))
            throw new IllegalArgumentException("Only H2 file and PostgreSQL databases are supported.");
        Plan plan = Plan.read(JSON.readTree(Path.of(args[0]).toFile()));
        try (Connection connection = DriverManager.getConnection(h2Existing(url), System.getenv("BAOBAB_PURGE_USER"),
                System.getenv("BAOBAB_PURGE_PASSWORD"))) {
            JSON.writerWithDefaultPrettyPrinter().writeValue(report.toFile(), purge(connection, plan));
        }
    }

    private static String h2Existing(String url) {
        return url.startsWith("jdbc:h2:") ? url + ";IFEXISTS=TRUE" : url;
    }

    /** Purges in one transaction where the database allows; deletes files only after it commits. */
    public static ObjectNode purge(Connection connection, Plan plan) throws SQLException, IOException {
        if (plan.appId() == null || plan.appId().isBlank()) throw new IllegalArgumentException("The plan names no app.");
        var report = JSON.createObjectNode();
        var rows = report.putObject("rows");
        Map<String, String> tables = tables(connection);
        Set<String> documents = new LinkedHashSet<>(plan.documents());
        boolean wasAuto = connection.getAutoCommit();
        connection.setAutoCommit(false);
        List<String> filePaths;
        try {
            filePaths = files(connection, tables, documents);
            // Attachments on the app's comments go with them.
            if (tables.containsKey("tabcomment") && !documents.isEmpty())
                count(rows, "tabfile (comment attachments)", delete(connection, tables, "tabfile",
                        "attached_to_type='Comment' AND attached_to_id IN (SELECT CAST(id AS VARCHAR(64)) FROM "
                                + quote(tables.get("tabcomment")) + " WHERE reference_type IN (" + marks(documents.size()) + "))", documents));
            count(rows, "tabfile", deleteIn(connection, tables, "tabfile", "attached_to_type", documents));
            for (var entry : BY_DOCUMENT.entrySet())
                count(rows, entry.getKey(), deleteIn(connection, tables, entry.getKey(), entry.getValue(), documents));
            count(rows, "tabrolepermission (module)", delete(connection, tables, "tabrolepermission", "module=?", List.of(plan.appId())));
            count(rows, "tabwebpage", delete(connection, tables, "tabwebpage", "module=?", List.of(plan.appId())));
            count(rows, "tabinstalledapp", delete(connection, tables, "tabinstalledapp", "app_id=?", List.of(plan.appId())));
            count(rows, "tabinstalledappevent", delete(connection, tables, "tabinstalledappevent", "app_id=?", List.of(plan.appId())));
            if (!plan.packageName().isBlank())
                count(rows, "tabbackgroundjob", delete(connection, tables, "tabbackgroundjob", "job_class LIKE ?", List.of(plan.packageName() + ".%")));
            purgeRuns(connection, tables, documents, rows);
            purgeHistory(connection, tables, plan, documents, rows);
            var dropped = report.putArray("tablesDropped");
            for (String table : plan.tables()) {
                String actual = tables.get(table.toLowerCase(Locale.ROOT));
                if (actual == null) continue;
                try (var statement = connection.createStatement()) {
                    statement.execute("DROP TABLE IF EXISTS " + quote(actual) + " CASCADE");
                }
                dropped.add(actual);
            }
            connection.commit();
        } catch (SQLException | RuntimeException failure) {
            connection.rollback();
            throw failure;
        } finally {
            connection.setAutoCommit(wasAuto);
        }
        report.put("filesRemoved", removeFiles(plan.filesRoot(), filePaths));
        return report;
    }

    /** Stored files attached to the app's documents, or to the app's comments, that live in the files folder. */
    private static List<String> files(Connection connection, Map<String, String> tables, Set<String> documents) throws SQLException {
        var paths = new ArrayList<String>();
        if (!tables.containsKey("tabfile") || documents.isEmpty()) return paths;
        String file = quote(tables.get("tabfile"));
        // storage_path is usually kept in the additional_data JSON column rather than a column of its own.
        Set<String> columns = columns(connection, tables.get("tabfile"));
        String pathColumn = columns.contains("storage_path") ? "storage_path" : columns.contains("additional_data") ? "additional_data" : null;
        if (pathColumn == null) return paths;
        String sql = "SELECT " + pathColumn + " FROM " + file + " WHERE (attached_to_type IN (" + marks(documents.size()) + ")";
        var args = new ArrayList<Object>(documents);
        if (tables.containsKey("tabcomment")) {
            sql += " OR (attached_to_type='Comment' AND attached_to_id IN (SELECT CAST(id AS VARCHAR(64)) FROM "
                    + quote(tables.get("tabcomment")) + " WHERE reference_type IN (" + marks(documents.size()) + "))))";
            args.addAll(documents);
        } else {
            sql += ")";
        }
        try (var statement = prepare(connection, sql, args); ResultSet rs = statement.executeQuery()) {
            while (rs.next()) {
                String value = rs.getString(1);
                String path = pathColumn.equals("storage_path") ? value : storagePath(value);
                if (path != null && !path.isBlank()) paths.add(path);
            }
        }
        return paths;
    }

    private static String storagePath(String json) {
        if (json == null || json.isBlank()) return null;
        try {
            JsonNode node = JSON.readTree(json);
            if (node.isTextual()) node = JSON.readTree(node.asText()); // Some drivers return JSON as a quoted string.
            JsonNode path = node.path("storage_path");
            return path.isTextual() ? path.asText() : null;
        } catch (IOException unreadable) {
            return null;
        }
    }

    private static Set<String> columns(Connection connection, String table) throws SQLException {
        var columns = new java.util.HashSet<String>();
        try (ResultSet rs = connection.getMetaData().getColumns(null, null, table, "%")) {
            while (rs.next()) columns.add(rs.getString("COLUMN_NAME").toLowerCase(Locale.ROOT));
        }
        return columns;
    }

    private static void purgeRuns(Connection connection, Map<String, String> tables, Set<String> documents, ObjectNode rows) throws SQLException {
        if (!tables.containsKey("baobab_automation_run") || documents.isEmpty()) return;
        String runs = "SELECT id FROM " + quote(tables.get("baobab_automation_run")) + " WHERE reference_type IN (" + marks(documents.size()) + ")";
        for (String child : RUN_CHILDREN)
            count(rows, child, delete(connection, tables, child, "run_id IN (" + runs + ")", documents));
        count(rows, "baobab_automation_run", deleteIn(connection, tables, "baobab_automation_run", "reference_type", documents));
    }

    /** Forget the app's migrations, so installing it again creates its tables again. */
    private static void purgeHistory(Connection connection, Map<String, String> tables, Plan plan, Set<String> documents, ObjectNode rows)
            throws SQLException {
        var schemaFiles = new ArrayList<String>();
        for (String document : documents)
            for (String prefix : List.of("runtime_prepare_", "runtime_relations_"))
                schemaFiles.add(prefix + document.toLowerCase(Locale.ROOT) + ".xml");
        if (tables.containsKey("baobab_applied_changelog")) {
            var keys = new ArrayList<Object>();
            for (String file : schemaFiles) {
                keys.add("runtime/" + file);
                keys.add("inputs/" + file);
            }
            String sql = "changelog_key LIKE ?" + (keys.isEmpty() ? "" : " OR changelog_key IN (" + marks(keys.size()) + ")");
            var args = new ArrayList<Object>();
            args.add("app/" + plan.appId() + "/%");
            args.addAll(keys);
            count(rows, "baobab_applied_changelog", delete(connection, tables, "baobab_applied_changelog", sql, args));
        }
        if (!tables.containsKey("databasechangelog")) return;
        int removed = 0;
        for (String file : schemaFiles)
            removed += delete(connection, tables, "databasechangelog", "filename=? OR filename LIKE ?", List.of(file, "%/" + file));
        // App changelog file names can repeat across apps, so match the app's own changeset ids too.
        for (var changelog : plan.changelogs())
            for (String id : changelog.ids())
                removed += delete(connection, tables, "databasechangelog", "id=? AND (filename=? OR filename LIKE ?)",
                        List.of(id, changelog.file(), "%/" + changelog.file()));
        count(rows, "databasechangelog", removed);
    }

    private static int removeFiles(Path root, List<String> paths) throws IOException {
        if (root == null) return 0;
        Path base = root.toAbsolutePath().normalize();
        int removed = 0;
        for (String stored : paths) {
            Path file = base.resolve(stored).normalize();
            // Never follow a stored path outside the files folder.
            if (!file.startsWith(base) || file.equals(base)) continue;
            if (Files.deleteIfExists(file)) removed++;
        }
        return removed;
    }

    private static int deleteIn(Connection connection, Map<String, String> tables, String table, String column, Collection<String> values)
            throws SQLException {
        if (values.isEmpty()) return 0;
        return delete(connection, tables, table, column + " IN (" + marks(values.size()) + ")", values);
    }

    private static int delete(Connection connection, Map<String, String> tables, String table, String where, Collection<?> args) throws SQLException {
        String actual = tables.get(table);
        if (actual == null) return 0;
        try (var statement = prepare(connection, "DELETE FROM " + quote(actual) + " WHERE " + where, args)) {
            return statement.executeUpdate();
        }
    }

    private static PreparedStatement prepare(Connection connection, String sql, Collection<?> args) throws SQLException {
        var statement = connection.prepareStatement(sql);
        int index = 1;
        for (Object arg : args) statement.setObject(index++, arg);
        return statement;
    }

    /** Every table, by lower-case name, so the same plan works whichever case the database stores names in. */
    private static Map<String, String> tables(Connection connection) throws SQLException {
        var tables = new LinkedHashMap<String, String>();
        try (ResultSet rs = connection.getMetaData().getTables(null, null, "%", new String[]{"TABLE"})) {
            while (rs.next()) {
                String schema = rs.getString("TABLE_SCHEM");
                if (schema != null && (schema.equalsIgnoreCase("INFORMATION_SCHEMA") || schema.equalsIgnoreCase("pg_catalog"))) continue;
                tables.putIfAbsent(rs.getString("TABLE_NAME").toLowerCase(Locale.ROOT), rs.getString("TABLE_NAME"));
            }
        }
        return tables;
    }

    private static void count(ObjectNode rows, String table, int removed) {
        if (removed > 0) rows.put(table, rows.path(table).asInt() + removed);
    }

    private static String marks(int count) { return String.join(",", java.util.Collections.nCopies(count, "?")); }

    private static String quote(String identifier) { return "\"" + identifier.replace("\"", "\"\"") + "\""; }
}
