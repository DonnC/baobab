package com.baobab.cli;

import com.baobab.cli.support.Terminal;
import com.baobab.core.exception.BaobabValidationException;
import com.baobab.core.utils.BaobabJsonUtils;
import picocli.CommandLine.ArgGroup;
import picocli.CommandLine.Command;
import picocli.CommandLine.Option;
import picocli.CommandLine.Parameters;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.Callable;

/** Form layouts through the same API as the form builder, and a check of the database against the documents. */
@Command(name = "document", description = "Export and import form layouts, and check the database against the documents.",
        subcommands = {DocumentCommands.Export.class, DocumentCommands.Import.class, DocumentCommands.Check.class})
final class DocumentCommands {

    @Command(name = "export", description = "Write a document's form layout to a file, to change it and import it again.")
    static final class Export implements Callable<Integer> {
        @Parameters(paramLabel = "DOCUMENT", description = "The document type, such as Task.")
        String document;

        @Option(names = {"-o", "--output"}, description = "The file to write; prints the layout when left out.")
        Path output;

        @ArgGroup(exclusive = false, heading = "Running Baobab:%n")
        Api.Target target = new Api.Target();

        @Override
        public Integer call() {
            if (output != null && Files.exists(output)) throw new BaobabValidationException(output + " exists; choose a new file.");
            Map<String, Object> authoring = map(new Api(target).get(path(document, false)));
            String layout = BaobabJsonUtils.toPrettyJson(authoring.get("vant_schema")) + "\n";
            if (output == null) {
                System.out.print(layout);
                return 0;
            }
            try {
                Files.writeString(output, layout);
            } catch (IOException error) {
                throw new UncheckedIOException(error);
            }
            Terminal.ok("Wrote " + output);
            return 0;
        }
    }

    @Command(name = "import", description = "Save a form layout file, with the same checks as the form builder. The server must run in builder mode.")
    static final class Import implements Callable<Integer> {
        @Parameters(paramLabel = "FILE", description = "A form layout, such as one written by `baobab document export`.")
        Path file;

        @Option(names = "--check", description = "Say what would change, and save nothing.")
        boolean check;

        @ArgGroup(exclusive = false, heading = "Running Baobab:%n")
        Api.Target target = new Api.Target();

        @Override
        public Integer call() {
            Map<String, Object> layout = read(file);
            String document = layout.get("name").toString().strip();
            Api api = new Api(target);
            Map<String, Object> before;
            try {
                before = map(api.get(path(document, false)));
            } catch (Api.NotFound missing) {
                before = null;
                requireApp(api, layout);
            }
            Map<String, Object> after = map(api.put(path(document, check), Map.of("vant_schema", layout)));
            Terminal.ok(document + (check ? " can be saved" : " saved") + (before == null ? " as a new document." : "."));
            changes(before, after).forEach(Terminal::say);
            return 0;
        }
    }

    @Command(name = "check", description = "Say where the database differs from the documents. Changes nothing; exits with 1 when something needs doing.")
    static final class Check implements Callable<Integer> {
        @Parameters(arity = "0..1", paramLabel = "DOCUMENT", description = "One document type; all of them when left out.")
        String document;

        @Option(names = "--json", description = "Print the server's answer as JSON.")
        boolean json;

        @ArgGroup(exclusive = false, heading = "Running Baobab:%n")
        Api.Target target = new Api.Target();

        @Override
        public Integer call() {
            Map<String, Object> result = map(new Api(target).get("/api/system/schema" + (document == null ? "" : "?document=" + Api.encode(document))));
            List<Map<String, Object>> found = result.get("differences") instanceof List<?> list
                    ? list.stream().map(DocumentCommands::map).toList() : List.of();
            long open = found.stream().filter(item -> Boolean.TRUE.equals(item.get("needs_action"))).count();
            if (json) {
                System.out.println(BaobabJsonUtils.toPrettyJson(result));
                return open > 0 ? 1 : 0;
            }
            Map<String, List<Map<String, Object>>> byName = new LinkedHashMap<>();
            for (Map<String, Object> item : found) {
                byName.computeIfAbsent(String.valueOf(Objects.requireNonNullElse(item.get("document"), item.get("table"))), key -> new ArrayList<>()).add(item);
            }
            byName.forEach((name, items) -> {
                Terminal.say(name);
                items.forEach(item -> Terminal.say("  " + (item.get("field") == null ? "" : item.get("field") + ": ") + item.get("detail") + "."));
            });
            Object checked = result.getOrDefault("checked", 0);
            Terminal.say(checked + ("1".equals(String.valueOf(checked)) ? " document" : " documents") + " checked, "
                    + (open == 0 ? "nothing" : String.valueOf(open)) + " to look at.");
            return open > 0 ? 1 : 0;
        }
    }

    private static String path(String document, boolean check) {
        return "/api/core/document/" + Api.encode(document) + "/authoring" + (check ? "?check=true" : "");
    }

    static Map<String, Object> read(Path file) {
        if (!Files.isRegularFile(file)) throw new BaobabValidationException("There is no file " + file);
        Map<String, Object> layout;
        try {
            layout = BaobabJsonUtils.toMap(Files.readString(file));
        } catch (IOException error) {
            throw new UncheckedIOException(error);
        } catch (RuntimeException invalid) {
            throw new BaobabValidationException(file.getFileName() + " is not valid JSON.");
        }
        if (!(layout.get("name") instanceof String name) || name.isBlank()) {
            throw new BaobabValidationException(file.getFileName() + " is not a form layout: it needs the document type in \"name\".");
        }
        return layout;
    }

    /** A new document is written into its app, so the app has to be there. */
    private static void requireApp(Api api, Map<String, Object> layout) {
        Object module = layout.get("module");
        if ("core".equals(module)) return;
        LinkedHashSet<String> apps = new LinkedHashSet<>();
        if (api.get("/api/system/apps") instanceof List<?> list) list.forEach(item -> apps.add(String.valueOf(map(item).get("appId"))));
        if (!apps.contains(String.valueOf(module))) {
            throw new BaobabValidationException("There is no app " + module + ". Set \"module\" to one of: " + String.join(", ", apps.stream().sorted().toList()));
        }
    }

    /** The fields the save adds, removes and changes. */
    static List<String> changes(Map<String, Object> before, Map<String, Object> after) {
        Map<String, Object> old = fields(before);
        Map<String, Object> now = fields(after);
        List<String> lines = new ArrayList<>();
        addLine(lines, "Adds", now.keySet().stream().filter(name -> !old.containsKey(name)).toList());
        addLine(lines, "Removes", old.keySet().stream().filter(name -> !now.containsKey(name)).toList());
        addLine(lines, "Changes", now.keySet().stream().filter(name -> old.containsKey(name) && !old.get(name).equals(now.get(name))).toList());
        return lines;
    }

    private static void addLine(List<String> lines, String label, List<String> names) {
        if (!names.isEmpty()) lines.add("  " + label + ": " + String.join(", ", names));
    }

    private static Map<String, Object> fields(Map<String, Object> record) {
        Map<String, Object> fields = new LinkedHashMap<>();
        if (record != null && map(record.get("extracted_schema")).get("fields") instanceof List<?> list) {
            list.forEach(field -> fields.put(String.valueOf(map(field).get("fieldname")), field));
        }
        return fields;
    }

    @SuppressWarnings("unchecked")
    static Map<String, Object> map(Object value) {
        return value instanceof Map<?, ?> map ? (Map<String, Object>) map : Map.of();
    }
}
