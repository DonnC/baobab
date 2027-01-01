package com.baobab.cli;

import com.baobab.core.exception.BaobabConfigurationException;
import com.baobab.core.metadata.BResourceDefinition;
import com.baobab.core.module.BaobabAppManifest;
import com.baobab.core.module.InstalledAppsState.InstalledAppEntry;
import com.baobab.core.tools.AppDataPurge;
import com.baobab.core.utils.BaobabJsonUtils;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/** Removes an app's records, tables and files with the framework's purge, reading the plan from the app's own files. */
final class AppPurge {

    private static final Pattern METADATA = Pattern.compile("(?:^|/)baobab/metadata/[^/]+\\.bresource\\.json$");
    private static final Pattern CHANGELOG = Pattern.compile("(?:^|/)db/changelog/(?:updates/)?[^/]+\\.(?:xml|ya?ml)$");
    private static final Pattern CHANGESET_ID = Pattern.compile("<changeSet\\b[^>]*\\bid=\"([^\"]+)\"|^\\s*-?\\s*id:\\s*['\"]?([^'\"\\s]+)", Pattern.MULTILINE);
    private static final Pattern CREATE_TABLE = Pattern.compile("<createTable\\b[^>]*\\btableName=\"([^\"]+)\"|createTable:\\s*\\n\\s*tableName:\\s*['\"]?([^'\"\\s]+)");

    private AppPurge() {
    }

    static Map<String, Object> purge(Workspace workspace, Path module, BaobabAppManifest app) {
        AppDataPurge.Plan plan = plan(workspace, module, app);
        try (Connection connection = Database.of(workspace).connect()) {
            Map<String, Object> report = BaobabJsonUtils.toMap(AppDataPurge.purge(connection, plan).toString());
            for (String document : plan.documents()) {
                for (String folder : List.of("runtime-schema", "schema")) {
                    Files.deleteIfExists(workspace.dataDir().resolve(folder + "/runtime_prepare_" + document + ".xml"));
                    Files.deleteIfExists(workspace.dataDir().resolve(folder + "/runtime_relations_" + document + ".xml"));
                }
            }
            return report;
        } catch (SQLException | IOException error) {
            throw new BaobabConfigurationException("Removing " + app.appId() + "'s data failed, and nothing was removed from the database: "
                    + error.getMessage(), error);
        }
    }

    static AppDataPurge.Plan plan(Workspace workspace, Path module, BaobabAppManifest app) {
        List<String> documents = new ArrayList<>();
        List<String> tables = new ArrayList<>();
        List<AppDataPurge.Changelog> changelogs = new ArrayList<>();
        try (Stream<Path> files = Files.walk(module)) {
            for (Path file : files.filter(Files::isRegularFile).sorted().toList()) {
                String relative = module.relativize(file).toString().replace('\\', '/');
                if (("/" + relative).contains("/target/") || ("/" + relative).contains("/node_modules/")) continue;
                if (METADATA.matcher(relative).find()) {
                    Map<String, Object> definition = BaobabJsonUtils.toMap(Files.readString(file));
                    addOnce(documents, definition.get("resource_name"));
                    addOnce(tables, definition.get("resource_name") instanceof String name ? BResourceDefinition.tableFor(name) : null);
                } else if (CHANGELOG.matcher(relative).find()) {
                    String text = Files.readString(file);
                    List<String> ids = new ArrayList<>();
                    for (Matcher id = CHANGESET_ID.matcher(text); id.find(); ) ids.add(id.group(1) != null ? id.group(1) : id.group(2));
                    if (!ids.isEmpty()) changelogs.add(new AppDataPurge.Changelog(file.getFileName().toString(), ids));
                    for (Matcher table = CREATE_TABLE.matcher(text); table.find(); ) addOnce(tables, table.group(1) != null ? table.group(1) : table.group(2));
                }
            }
        } catch (IOException error) {
            throw new UncheckedIOException(error);
        }
        // The other apps' ids keep this purge off their custom fields when one id starts with another.
        List<String> others = Apps.state(workspace).apps().stream().map(InstalledAppEntry::appId)
                .filter(id -> !id.equals(app.appId())).sorted().toList();
        return new AppDataPurge.Plan(app.appId(), app.packageName(), documents, tables, changelogs,
                workspace.dataDir().resolve("files"), others);
    }

    /** A short account of what the purge removed. */
    static String describe(Map<String, Object> report) {
        long rows = report.get("rows") instanceof Map<?, ?> counts
                ? counts.values().stream().mapToLong(count -> count instanceof Number number ? number.longValue() : 0).sum() : 0;
        int tables = report.get("tablesDropped") instanceof List<?> dropped ? dropped.size() : 0;
        Object files = report.getOrDefault("filesRemoved", 0);
        return rows + " records, " + tables + " tables and " + files + " files removed";
    }

    private static void addOnce(List<String> list, Object value) {
        if (value != null && !value.toString().isBlank() && !list.contains(value.toString())) list.add(value.toString());
    }
}
