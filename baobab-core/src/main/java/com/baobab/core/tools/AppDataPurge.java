package com.baobab.core.tools;

import java.util.Collections;
import java.util.HashSet;
import java.util.function.Predicate;
import tools.jackson.core.JacksonException;
import com.baobab.core.utils.BaobabConstants;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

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
 * files. Rows in shared framework tables are removed only when they belong to those document types, that module or
 * the app's bots (Bot records with its app id, their runs, steps and run files).
 *
 * <pre>BAOBAB_PURGE_URL, BAOBAB_PURGE_USER, BAOBAB_PURGE_PASSWORD  java ... AppDataPurge plan.json report.json</pre>
 */
public final class AppDataPurge {
    private static final ObjectMapper JSON = JsonMapper.builderWithJackson2Defaults().build();

    /** Shared framework tables and the column that names the document a row belongs to. */
    private static final Map<String, String> BY_DOCUMENT = Map.ofEntries(
            Map.entry("tabversion", "ref_type"), Map.entry("tabcomment", "reference_type"),
            Map.entry("tabworkflowaction", "reference_type"), Map.entry("tabexceptionlog", "reference_type"),
            Map.entry("tabrecordshare", "ref_type"),
            Map.entry("tabclientscript", "document_type"), Map.entry("tabrolepermission", "document_type"),
            Map.entry("tabnamingsequence", "resource_name"), Map.entry("baobab_automation_inbox", "reference_type"));
    /** Automation tables keyed by run, cleared for runs about the app's documents. */
    private AppDataPurge() {}

    public record Changelog(String file, List<String> ids) {}

    /**
     * {@code otherAppIds} are the workspace's other apps, so fields of an app whose prefix starts with this one's
     * ({@code custom_hr_extra_} for {@code hr-extra} against {@code custom_hr_} for {@code hr}) are left alone.
     */
    public record Plan(String appId, String packageName, List<String> documents, List<String> tables, List<Changelog> changelogs,
                       Path filesRoot, List<String> otherAppIds) {
        public Plan(String appId, String packageName, List<String> documents, List<String> tables, List<Changelog> changelogs,
                    Path filesRoot) {
            this(appId, packageName, documents, tables, changelogs, filesRoot, List.of());
        }

        static Plan read(JsonNode node) {
            var changelogs = new ArrayList<Changelog>();
            node.path("changelogs").forEach(c -> changelogs.add(new Changelog(c.path("file").asString(""), strings(c.path("ids")))));
            String files = node.path("filesRoot").asString("");
            return new Plan(node.path("appId").asString(""), node.path("packageName").asString(""), strings(node.path("documents")),
                    strings(node.path("tables")), changelogs, files.isBlank() ? null : Path.of(files), strings(node.path("otherAppIds")));
        }

        private static List<String> strings(JsonNode array) {
            var values = new ArrayList<String>();
            array.forEach(value -> values.add(value.asString("")));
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
            filePaths.addAll(botRunFiles(connection, tables, plan.appId(), documents));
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
            purgeBots(connection, tables, plan.appId(), documents, rows);
            purgeHistory(connection, tables, plan, documents, rows);
            purgeCustomFields(connection, tables, plan, report);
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
        if (!tables.containsKey("tabfile") || documents.isEmpty()) return new ArrayList<>();
        String where = "(attached_to_type IN (" + marks(documents.size()) + ")";
        var args = new ArrayList<Object>(documents);
        if (tables.containsKey("tabcomment")) {
            where += " OR (attached_to_type='Comment' AND attached_to_id IN (SELECT CAST(id AS VARCHAR(64)) FROM "
                    + quote(tables.get("tabcomment")) + " WHERE reference_type IN (" + marks(documents.size()) + "))))";
            args.addAll(documents);
        } else {
            where += ")";
        }
        return storedPaths(connection, tables, where, args);
    }

    /** The files-folder paths of the File rows matching {@code where}. */
    private static List<String> storedPaths(Connection connection, Map<String, String> tables, String where, List<?> args) throws SQLException {
        var paths = new ArrayList<String>();
        if (!tables.containsKey("tabfile")) return paths;
        // storage_path is usually kept in the additional_data JSON column rather than a column of its own.
        Set<String> columns = columns(connection, tables.get("tabfile"));
        String pathColumn = columns.contains("storage_path") ? "storage_path" : columns.contains("additional_data") ? "additional_data" : null;
        if (pathColumn == null) return paths;
        String sql = "SELECT " + pathColumn + " FROM " + quote(tables.get("tabfile")) + " WHERE " + where;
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
            if (node.isString()) node = JSON.readTree(node.asString("")); // Some drivers return JSON as a quoted string.
            JsonNode path = node.path("storage_path");
            return path.isString() ? path.asString("") : null;
        } catch (JacksonException unreadable) {
            return null;
        }
    }

    /**
     * The fields the app added to other documents: their columns, live or retired ({@code __del_<stamp>_custom_<app>_...}),
     * are dropped, and values kept in a record's JSON ({@code additional_data}) are removed. The app's own tables are
     * dropped whole later.
     */
    private static void purgeCustomFields(Connection connection, Map<String, String> tables, Plan plan, ObjectNode report)
            throws SQLException {
        String prefix = BaobabConstants.Customization.fieldPrefix(plan.appId());
        List<String> others = plan.otherAppIds().stream().map(BaobabConstants.Customization::fieldPrefix)
                .filter(other -> other.length() > prefix.length() && other.startsWith(prefix)).toList();
        Predicate<String> owned = name -> {
            String bare = name.toLowerCase(Locale.ROOT).replaceFirst("^__del_\\d+_", "");
            return bare.startsWith(prefix) && others.stream().noneMatch(bare::startsWith);
        };
        Set<String> appTables = new HashSet<>();
        plan.tables().forEach(table -> appTables.add(table.toLowerCase(Locale.ROOT)));
        boolean postgres = connection.getMetaData().getDatabaseProductName().toLowerCase(Locale.ROOT).contains("postgres");
        var droppedColumns = report.putArray("customColumnsDropped");
        int values = 0;
        for (var table : tables.entrySet()) {
            if (appTables.contains(table.getKey())) continue;
            List<String> columns = actualColumns(connection, table.getValue());
            for (String column : columns) {
                if (!owned.test(column)) continue;
                try (var statement = connection.createStatement()) {
                    statement.execute("ALTER TABLE " + quote(table.getValue()) + " DROP COLUMN " + quote(column));
                }
                droppedColumns.add(table.getValue() + "." + column);
            }
            String data = columns.stream().filter(column -> column.equalsIgnoreCase("additional_data")).findFirst().orElse(null);
            boolean hasId = columns.stream().anyMatch(column -> column.equalsIgnoreCase("id"));
            if (data != null && hasId) values += removeJsonValues(connection, table.getValue(), data, prefix, owned, postgres);
        }
        report.put("customValuesRemoved", values);
    }

    /** Removes the app's keys from each record's JSON, in Java, so it works alike on H2 (text) and PostgreSQL (jsonb). */
    private static int removeJsonValues(Connection connection, String table, String column, String prefix,
                                        Predicate<String> owned, boolean postgres) throws SQLException {
        // H2 keeps the JSON as text already; PostgreSQL's jsonb is read and matched as text.
        String text = postgres ? "CAST(" + quote(column) + " AS TEXT)" : quote(column);
        String select = "SELECT id, " + text + " FROM " + quote(table) + " WHERE " + text + " LIKE ?";
        String update = "UPDATE " + quote(table) + " SET " + quote(column) + " = " + (postgres ? "CAST(? AS jsonb)" : "?") + " WHERE id = ?";
        int changed = 0;
        try (var query = prepare(connection, select, List.of("%\"" + prefix + "%"));
             ResultSet rows = query.executeQuery();
             var write = connection.prepareStatement(update)) {
            while (rows.next()) {
                JsonNode json;
                try {
                    json = JSON.readTree(rows.getString(2));
                } catch (JacksonException unreadable) {
                    continue;
                }
                if (!(json instanceof ObjectNode object)) continue;
                if (!object.properties().removeIf(entry -> owned.test(entry.getKey()))) continue;
                write.setString(1, object.toString());
                write.setObject(2, rows.getObject(1));
                write.executeUpdate();
                changed++;
            }
        }
        return changed;
    }

    /** Column names as the database stores them, for quoting in DDL. */
    private static List<String> actualColumns(Connection connection, String table) throws SQLException {
        var columns = new ArrayList<String>();
        try (ResultSet rs = connection.getMetaData().getColumns(null, null, table, "%")) {
            while (rs.next()) columns.add(rs.getString("COLUMN_NAME"));
        }
        return columns;
    }

    private static Set<String> columns(Connection connection, String table) throws SQLException {
        var columns = new HashSet<String>();
        try (ResultSet rs = connection.getMetaData().getColumns(null, null, table, "%")) {
            while (rs.next()) columns.add(rs.getString("COLUMN_NAME").toLowerCase(Locale.ROOT));
        }
        return columns;
    }

    /**
     * The app's bots go with it: their Bot records, and the runs of its bots or about its documents (any app's bot),
     * with their steps and the files attached to them.
     */
    private static void purgeBots(Connection connection, Map<String, String> tables, String appId, Set<String> documents, ObjectNode rows)
            throws SQLException {
        if (!tables.containsKey("tabbot")) return;
        String runs = botRuns(tables, documents);
        if (runs != null) {
            List<Object> args = botRunArgs(appId, documents);
            if (tables.containsKey("tabfile"))
                count(rows, "tabfile (bot runs)", delete(connection, tables, "tabfile",
                        "attached_to_type='BotRun' AND attached_to_id IN (SELECT CAST(id AS VARCHAR(64)) FROM (" + runs + ") app_runs)", args));
            if (tables.containsKey("tabbotrunstep"))
                count(rows, "tabbotrunstep", delete(connection, tables, "tabbotrunstep",
                        "run IN (SELECT id FROM (" + runs + ") app_runs)", args));
            // A run kept elsewhere may name a removed run as its parent; it loses the link, not its own record.
            try (var statement = prepare(connection, "UPDATE " + quote(tables.get("tabbotrun")) + " SET parent_run=NULL WHERE parent_run IN (SELECT id FROM ("
                    + runs + ") app_runs)", args)) {
                statement.executeUpdate();
            }
            count(rows, "tabbotrun", delete(connection, tables, "tabbotrun", "id IN (SELECT id FROM (" + runs + ") app_runs)", args));
        }
        count(rows, "tabbot", delete(connection, tables, "tabbot", "app=?", List.of(appId)));
    }

    /** The ids of the runs to remove, as a query taking {@link #botRunArgs}, or null without the bot tables. */
    private static String botRuns(Map<String, String> tables, Set<String> documents) {
        if (!tables.containsKey("tabbot") || !tables.containsKey("tabbotrun")) return null;
        String run = quote(tables.get("tabbotrun"));
        return "SELECT id FROM " + run + " WHERE bot IN (SELECT id FROM " + quote(tables.get("tabbot")) + " WHERE app=?)"
                + (documents.isEmpty() ? "" : " OR reference_type IN (" + marks(documents.size()) + ")");
    }

    private static List<Object> botRunArgs(String appId, Set<String> documents) {
        List<Object> args = new ArrayList<>();
        args.add(appId);
        args.addAll(documents);
        return args;
    }

    /** Stored files attached to the runs {@link #purgeBots} removes: screenshots and other files the bots kept. */
    private static List<String> botRunFiles(Connection connection, Map<String, String> tables, String appId, Set<String> documents)
            throws SQLException {
        String runs = botRuns(tables, documents);
        if (runs == null || !tables.containsKey("tabfile")) return new ArrayList<>();
        return storedPaths(connection, tables, "attached_to_type='BotRun' AND attached_to_id IN (SELECT CAST(id AS VARCHAR(64)) FROM ("
                + runs + ") app_runs)", botRunArgs(appId, documents));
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
        if (removed > 0) rows.put(table, rows.path(table).asInt(0) + removed);
    }

    private static String marks(int count) { return String.join(",", Collections.nCopies(count, "?")); }

    private static String quote(String identifier) { return "\"" + identifier.replace("\"", "\"\"") + "\""; }
}
