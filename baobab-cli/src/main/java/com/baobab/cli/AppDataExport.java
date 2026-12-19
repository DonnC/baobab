package com.baobab.cli;

import com.baobab.cli.support.Terminal;
import com.baobab.core.exception.BaobabValidationException;
import com.baobab.core.module.BaobabAppManifest;
import com.baobab.core.utils.BaobabJsonUtils;
import picocli.CommandLine.Mixin;
import picocli.CommandLine.Command;
import picocli.CommandLine.Option;
import picocli.CommandLine.Parameters;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.stream.Stream;

/**
 * Writes records from a running Baobab into an app as its sample or starting data. Records are read through the
 * document API, so the file holds what the acting user may see. Links between exported records become
 * {@code {"$ref": key}}; links to anything else are dropped, since ids differ on every installation.
 */
@Command(name = "export-data", description = "Save records from a running Baobab into an app, as its sample or starting data.")
final class AppDataExport implements Callable<Integer> {

    private static final Set<String> SYSTEM_FIELDS = Set.of("id", "name", "owner", "created_by", "modified_by", "created_at",
            "modified_at", "docstatus", "version", "idx", "parent", "parent_type", "parent_field", "tenant_id", "_version");
    private static final List<String> COMMENT_FIELDS = List.of("comment_type", "reference_type", "comment_by", "content");
    private static final Set<String> SYSTEM_AUTHORS = Set.of("admin@baobab.local", "system");
    private static final int PAGE = 500;

    @Parameters(paramLabel = "APP", description = "The app the data belongs to.")
    String name;

    @Option(names = {"-d", "--document"}, paramLabel = "DOCUMENT", description = "A document to export; repeat it. Default: all the app's documents.")
    List<String> documents = new ArrayList<>();

    /** Sample data loads when someone asks for it; seed data goes into every workspace. */
    enum Kind { sample, seed }

    @Option(names = "--kind", defaultValue = "sample", description = "${COMPLETION-CANDIDATES}: sample loads when someone asks for it, seed goes into every workspace. Default: ${DEFAULT-VALUE}.")
    Kind kind;

    @Option(names = "--fixed-dates", description = "Keep dates as they are. By default dates are saved relative to today, so sample data never looks old.")
    boolean fixedDates;

    @Option(names = "--comments", negatable = true, description = "Include comments. Default: on for sample data, off for seed data.")
    Boolean comments;

    @Option(names = {"-o", "--output"}, description = "Default: the app's src/main/resources/baobab/data/<kind>/<app>.json.")
    Path output;

    @Option(names = "--force", description = "Replace an existing file.")
    boolean force;

    @Mixin
    Api.Target target;

    record Document(String name, Map<String, Map<String, Object>> fields, boolean child) {
        Map<String, String> byType(Set<String> types) {
            Map<String, String> found = new LinkedHashMap<>();
            fields.forEach((field, spec) -> {
                Object options = spec.get("options");
                if (types.contains(String.valueOf(spec.get("fieldtype")).toLowerCase()) && options != null && !options.toString().isBlank()) {
                    found.put(field, options.toString().strip());
                }
            });
            return found;
        }

        Map<String, String> links() {
            return byType(Set.of("link"));
        }

        Map<String, String> tables() {
            return byType(Set.of("table", "childtable"));
        }
    }

    @Override
    public Integer call() {
        Workspace workspace = Workspace.current();
        workspace.requireDevelopment("app export-data");
        Map.Entry<Path, BaobabAppManifest> app = Apps.find(workspace, name);
        Map<String, Document> metadata = metadata(app.getKey());
        List<String> chosen = documents.isEmpty() ? metadata.values().stream().filter(doc -> !doc.child()).map(Document::name).toList() : documents;
        List<String> unknown = chosen.stream().filter(doc -> !metadata.containsKey(doc)).toList();
        if (!unknown.isEmpty()) throw new BaobabValidationException(app.getValue().appId() + " has no document " + String.join(", ", unknown)
                + "; choose from " + String.join(", ", metadata.keySet()) + ".");
        Path destination = output != null ? output : app.getKey().resolve("src/main/resources/baobab/data/" + kind + "/" + app.getValue().appId() + ".json");
        if (Files.exists(destination) && !force) throw new BaobabValidationException(destination + " exists. Pass --force to replace it.");

        Api api = new Api(target);
        Map<String, List<Map<String, Object>>> records = new LinkedHashMap<>();
        for (String document : chosen) {
            List<Map<String, Object>> full = new ArrayList<>();
            for (Map<String, Object> row : list(api, document, null)) {
                full.add(asMap(api.get("/api/document/" + Api.encode(document) + "/" + Api.encode(String.valueOf(row.getOrDefault("id", row.get("name")))))));
            }
            records.put(document, full);
        }
        boolean withComments = comments != null ? comments : kind == Kind.sample;
        List<Map<String, Object>> found = withComments ? list(api, "Comment", List.of(List.of("reference_type", "in", chosen))) : List.of();
        Report report = new Report();
        Map<String, Object> data = build(metadata, records, found, LocalDate.now(), !fixedDates, report);
        try {
            Files.createDirectories(destination.toAbsolutePath().getParent());
            Files.writeString(destination, BaobabJsonUtils.toPrettyJson(data) + "\n");
        } catch (IOException error) {
            throw new UncheckedIOException(error);
        }
        Terminal.ok("Wrote " + report.records + " records" + (report.comments > 0 ? " (" + report.comments + " comments)" : "") + " to " + destination);
        report.dropped.forEach((field, count) -> Terminal.warn(count + " " + field + " links point outside the export and were left out."));
        return 0;
    }

    static final class Report {
        int records;
        int comments;
        final Map<String, Integer> dropped = new LinkedHashMap<>();
    }

    /** The app's documents and their fields, from its metadata files. */
    static Map<String, Document> metadata(Path module) {
        Map<String, Document> documents = new LinkedHashMap<>();
        Path folder = module.resolve("src/main/resources/baobab/metadata");
        if (!Files.isDirectory(folder)) return documents;
        try (Stream<Path> files = Files.list(folder)) {
            for (Path file : files.filter(f -> f.toString().endsWith(".bresource.json")).sorted().toList()) {
                Map<String, Object> definition = BaobabJsonUtils.toMap(Files.readString(file));
                Map<String, Map<String, Object>> fields = new LinkedHashMap<>();
                if (definition.get("fields") instanceof List<?> specs) {
                    for (Object spec : specs) if (spec instanceof Map<?, ?> map) fields.put(String.valueOf(map.get("fieldname")), asMap(map));
                }
                String document = String.valueOf(definition.get("resource_name"));
                documents.put(document, new Document(document, fields, false));
            }
        } catch (IOException error) {
            throw new UncheckedIOException(error);
        }
        // A document another holds as table rows is exported inside its parent, never on its own.
        Set<String> children = new HashSet<>();
        documents.values().forEach(doc -> children.addAll(doc.tables().values()));
        documents.replaceAll((key, doc) -> children.contains(key) ? new Document(doc.name(), doc.fields(), true) : doc);
        return documents;
    }

    /** Documents in an order where a record's links point to records already loaded, as far as cycles allow. */
    static List<String> order(List<String> documents, Map<String, Document> metadata) {
        List<String> remaining = new ArrayList<>(documents);
        List<String> ordered = new ArrayList<>();
        while (!remaining.isEmpty()) {
            String chosen = remaining.stream().min((a, b) -> Long.compare(unresolved(a, remaining, metadata), unresolved(b, remaining, metadata))).orElseThrow();
            ordered.add(chosen);
            remaining.remove(chosen);
        }
        return ordered;
    }

    private static long unresolved(String document, List<String> remaining, Map<String, Document> metadata) {
        return metadata.get(document).links().values().stream().filter(target -> remaining.contains(target) && !target.equals(document)).count();
    }

    /** API records as an app data file: keys, {@code $ref} links, optional {@code $days} dates and changes for back-links. */
    static Map<String, Object> build(Map<String, Document> metadata, Map<String, List<Map<String, Object>>> records,
                                     List<Map<String, Object>> comments, LocalDate today, boolean relativeDates, Report report) {
        List<String> order = order(new ArrayList<>(records.keySet()), metadata);
        Map<String, String> keyById = new HashMap<>();
        Set<String> used = new HashSet<>();
        for (String document : order) {
            for (Map<String, Object> record : records.get(document)) {
                String base = slug(document) + "-" + slug(String.valueOf(record.getOrDefault("name", record.get("id"))));
                String key = base;
                for (int n = 2; used.contains(key); n++) key = base + "-" + n;
                used.add(key);
                keyById.put(String.valueOf(record.get("id")), key);
            }
        }
        Set<String> loaded = new HashSet<>();
        List<Map<String, Object>> out = new ArrayList<>();
        List<Map<String, Object>> changes = new ArrayList<>();
        Converter converter = new Converter(metadata, keyById, loaded, today, relativeDates, report);
        for (String document : order) {
            for (Map<String, Object> record : records.get(document)) {
                String key = keyById.get(String.valueOf(record.get("id")));
                Map<String, Object> later = new LinkedHashMap<>();
                out.add(Map.of("key", key, "document", document, "values", converter.convert(metadata.get(document), record, later)));
                loaded.add(key);
                if (!later.isEmpty()) changes.add(Map.of("record", key, "values", later));
            }
        }
        for (Map<String, Object> comment : comments) {
            String target = keyById.get(String.valueOf(comment.get("reference_id")));
            // Comments the server wrote itself come from the app's hooks, which write them again on load.
            if (target == null || SYSTEM_AUTHORS.contains(String.valueOf(comment.get("comment_by")))) continue;
            Map<String, Object> values = new LinkedHashMap<>();
            for (String field : COMMENT_FIELDS) if (!empty(comment.get(field))) values.put(field, comment.get(field));
            values.put("reference_id", Map.of("$ref", target));
            out.add(Map.of("document", "Comment", "values", values));
            report.comments++;
        }
        report.records = out.size();
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("records", out);
        if (!changes.isEmpty()) data.put("changes", changes);
        return data;
    }

    private record Converter(Map<String, Document> metadata, Map<String, String> keyById, Set<String> loaded, LocalDate today,
                             boolean relativeDates, Report report) {
        Map<String, Object> convert(Document document, Map<String, Object> record, Map<String, Object> later) {
            Map<String, Object> values = new LinkedHashMap<>();
            record.forEach((field, value) -> {
                if (SYSTEM_FIELDS.contains(field) || !document.fields().containsKey(field) || empty(value)) return;
                String childType = document.tables().get(field);
                if (childType != null) {
                    Document child = metadata.get(childType);
                    if (child != null && value instanceof List<?> rows) {
                        List<Map<String, Object>> converted = rows.stream().filter(Map.class::isInstance)
                                .map(row -> convert(child, asMap(row), null)).filter(row -> !row.isEmpty()).toList();
                        values.put(field, converted);
                    }
                    return;
                }
                Object converted = value(document, field, value, later);
                if (converted != null) values.put(field, converted);
            });
            return values;
        }

        private Object value(Document document, String field, Object value, Map<String, Object> later) {
            if (document.links().containsKey(field)) {
                String target = keyById.get(String.valueOf(value));
                if (target == null) {
                    report.dropped.merge(document.name() + "." + field, 1, Integer::sum);
                    return null;
                }
                if (later != null && !loaded.contains(target)) {
                    later.put(field, Map.of("$ref", target));
                    return null;
                }
                return Map.of("$ref", target);
            }
            String type = String.valueOf(document.fields().get(field).get("fieldtype")).toLowerCase();
            if (type.equals("date") && relativeDates && value instanceof String text && text.matches("\\d{4}-\\d{2}-\\d{2}.*")) {
                return Map.of("$days", ChronoUnit.DAYS.between(today, LocalDate.parse(text.substring(0, 10))));
            }
            return value;
        }
    }

    private static List<Map<String, Object>> list(Api api, String document, List<?> filters) {
        List<Map<String, Object>> rows = new ArrayList<>();
        while (true) {
            String query = "?limit=" + PAGE + "&offset=" + rows.size() + (filters == null ? "" : "&filters=" + Api.encode(BaobabJsonUtils.toJson(filters)));
            Object batch = api.get("/api/document/" + Api.encode(document) + query);
            List<?> page = batch instanceof List<?> list ? list : List.of();
            page.forEach(row -> rows.add(asMap(row)));
            if (page.size() < PAGE) return rows;
        }
    }

    private static boolean empty(Object value) {
        return value == null || "".equals(value) || (value instanceof List<?> list && list.isEmpty());
    }

    private static String slug(String text) {
        String slug = text.toLowerCase().replaceAll("[^a-z0-9]+", "-").replaceAll("^-+|-+$", "");
        return slug.isEmpty() ? "record" : slug;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> asMap(Object value) {
        return value instanceof Map<?, ?> map ? (Map<String, Object>) map : Map.of();
    }
}
