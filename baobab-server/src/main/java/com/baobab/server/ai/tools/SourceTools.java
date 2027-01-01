package com.baobab.server.ai.tools;

import com.baobab.core.ai.BaobabAiTool;
import com.baobab.core.ai.BaobabAiToolContext;
import com.baobab.core.exception.BaobabNotFoundException;
import com.baobab.core.exception.BaobabValidationException;
import com.baobab.server.ai.BaobabAiProperties;
import com.baobab.server.runtime.BaobabRuntimeModeGuard;
import java.io.UncheckedIOException;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static com.baobab.server.ai.tools.AiSchemas.*;

/**
 * Framework and app source, for developer questions the docs do not answer. Offered only in developer (builder)
 * mode, never on live sites. Reads inside the workspace folder only, and skips build output, dependencies, the
 * private {@code .baobab} folder and files that look like they hold secrets.
 */
@Configuration
public class SourceTools {
    private static final Set<String> SKIP_DIRS = Set.of(".git", ".baobab", "node_modules", "target", "dist", ".angular",
            ".venv", "venv", "__pycache__", ".idea", ".vscode", "build", "coverage", ".gradle");
    private static final Set<String> EXTENSIONS = Set.of("java", "ts", "html", "scss", "css", "md", "mdx", "py", "xml",
            "json", "ftl", "sql", "yml", "yaml", "properties", "toml", "sh", "js", "mjs");
    private static final Pattern SECRET_NAME = Pattern.compile("(?i)(^\\.env|secret|credential|keyring|password|\\.pem$|\\.key$|"
            + "\\.p12$|\\.jks$|id_rsa|-local\\.|-prod\\.|lock\\.json$)");
    private static final long MAX_FILE = 512 * 1024;

    static Path root(BaobabAiProperties properties) {
        if (properties.getSourceRoot() != null && !properties.getSourceRoot().isBlank()) {
            return Paths.get(properties.getSourceRoot()).toAbsolutePath().normalize();
        }
        Path here = Paths.get("").toAbsolutePath().normalize();
        for (Path candidate = here; candidate != null; candidate = candidate.getParent()) {
            if (Files.isDirectory(candidate.resolve(".agents/skills"))) return candidate;
        }
        return here;
    }

    static boolean readable(Path root, Path file) {
        Path relative = root.relativize(file);
        for (Path part : relative) if (SKIP_DIRS.contains(part.toString())) return false;
        String name = file.getFileName().toString();
        int dot = name.lastIndexOf('.');
        return dot > 0 && EXTENSIONS.contains(name.substring(dot + 1)) && !SECRET_NAME.matcher(name).find();
    }

    static Path resolve(Path root, String path) {
        Path file = root.resolve(path).normalize();
        if (!file.startsWith(root) || !Files.isRegularFile(file) || !readable(root, file)) {
            throw new BaobabNotFoundException("Source file", path);
        }
        return file;
    }

    @Bean
    BaobabAiTool searchSourceTool(BaobabAiProperties properties, BaobabRuntimeModeGuard mode) {
        return new BaobabAiTool() {
            public String name() { return "search_source"; }
            public String description() {
                return "Developer mode only. Search the Baobab and app source for text (ignores case), to check how "
                        + "something really works when the docs are not enough. Returns file:line matches.";
            }
            public Map<String, Object> inputSchema() {
                return object(List.of("text"), "text", string("Text to find, e.g. requireUniqueValues"),
                        "path", string("Optional folder or file prefix, e.g. baobab-core/src/main"));
            }
            public boolean available(BaobabAiToolContext context) { return context.developerMode(); }
            public Object execute(Map<String, Object> input, BaobabAiToolContext context) {
                String needle = requireText(input, "text").toLowerCase(Locale.ROOT);
                Path root = root(properties);
                Path start = text(input, "path") == null ? root : root.resolve(text(input, "path")).normalize();
                if (!start.startsWith(root) || !Files.exists(start)) throw new BaobabValidationException("Path is outside the workspace or missing.");
                List<String> matches = new ArrayList<>();
                try (Stream<Path> files = Files.walk(start)) {
                    for (Path file : (Iterable<Path>) files.filter(Files::isRegularFile).filter(f -> readable(root, f))::iterator) {
                        if (Files.size(file) > MAX_FILE) continue;
                        List<String> lines;
                        try { lines = Files.readAllLines(file, StandardCharsets.UTF_8); } catch (IOException | UncheckedIOException binary) { continue; }
                        for (int i = 0; i < lines.size() && matches.size() < 60; i++) {
                            if (lines.get(i).toLowerCase(Locale.ROOT).contains(needle)) {
                                String line = lines.get(i).strip();
                                matches.add(root.relativize(file) + ":" + (i + 1) + ": " + (line.length() > 200 ? line.substring(0, 200) : line));
                            }
                        }
                        if (matches.size() >= 60) break;
                    }
                } catch (IOException exception) {
                    throw new BaobabValidationException("The source could not be searched: " + exception.getMessage());
                }
                return Map.of("matches", matches);
            }
        };
    }

    @Bean
    BaobabAiTool readSourceTool(BaobabAiProperties properties) {
        return new BaobabAiTool() {
            public String name() { return "read_source"; }
            public String description() {
                return "Developer mode only. Read a source file from the workspace, at most 400 lines from start_line.";
            }
            public Map<String, Object> inputSchema() {
                return object(List.of("path"), "path", string("Path from the workspace root, as search_source returns it"),
                        "start_line", integer("First line, default 1"));
            }
            public boolean available(BaobabAiToolContext context) { return context.developerMode(); }
            public Object execute(Map<String, Object> input, BaobabAiToolContext context) {
                Path root = root(properties);
                Path file = resolve(root, requireText(input, "path"));
                try {
                    List<String> lines = Files.readAllLines(file, StandardCharsets.UTF_8);
                    int start = Math.max(1, number(input, "start_line", 1, Integer.MAX_VALUE));
                    int end = Math.min(lines.size(), start + 399);
                    StringBuilder text = new StringBuilder();
                    for (int i = start; i <= end; i++) text.append(i).append(": ").append(lines.get(i - 1)).append('\n');
                    Map<String, Object> result = new LinkedHashMap<>();
                    result.put("path", root.relativize(file).toString());
                    result.put("lines", start + "-" + end + " of " + lines.size());
                    result.put("text", text.toString());
                    return result;
                } catch (IOException exception) {
                    throw new BaobabValidationException("The file could not be read: " + exception.getMessage());
                }
            }
        };
    }
}
