package com.baobab.server.ai;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Everything the assistant knows about Baobab, vant-flow and installed apps, read from markdown on the classpath
 * under {@value #ROOT}. Nothing is configured by hand: a skill, reference or doc page added there is indexed the next
 * time the server starts.
 *
 * <ul>
 *   <li>{@code baobab/skills/**} and {@code baobab/docs/**}: Baobab's agent skills and documentation, copied in
 *       when the server is built.</li>
 *   <li>{@code vant-flow/**}: the vant-flow skill from the package Desk is built with.</li>
 *   <li>{@code <app-id>/**}: an app's own knowledge, from its {@code src/main/resources/baobab/knowledge/<app-id>}.</li>
 * </ul>
 *
 * <p>The model always sees the {@link #primer() primer} (Baobab's and vant-flow's entry skills) and an
 * {@link #index() index} of every file's title and description. It reads the rest with {@link #search} and
 * {@link #read}. Search ranks heading-sized sections with BM25.</p>
 */
@Component
public class AiKnowledge {
    static final String ROOT = "baobab/knowledge/";
    private static final Logger log = LoggerFactory.getLogger(AiKnowledge.class);
    private static final Pattern FRONT_MATTER = Pattern.compile("\\A---\\r?\\n(.*?)\\r?\\n---\\r?\\n", Pattern.DOTALL);
    private static final Pattern WORD = Pattern.compile("[a-z0-9_]{2,}");
    private static final Set<String> STOP = Set.of("the", "and", "for", "are", "with", "that", "this", "you", "your",
            "from", "can", "not", "use", "how", "what", "when", "into", "its", "has", "have", "will", "but", "all",
            "any", "one", "each", "per", "was", "our", "out", "who", "why", "does", "is", "it", "to", "of", "in",
            "on", "or", "an", "as", "be", "by", "do", "if", "so", "at", "my", "me", "we", "a");
    static final List<String> PRIMER = List.of("baobab/skills/baobab/SKILL.md", "vant-flow/SKILL.md");
    private static final int READ_LIMIT = 20_000;

    /** One knowledge file. */
    public record Doc(String path, String source, String title, String description, String text) {}

    /** A ranked section, as returned to the model. */
    public record Hit(String path, String heading, String excerpt, double score) {}

    private record Section(Doc doc, String heading, String text, Map<String, Integer> terms, int length) {}

    private final Map<String, Doc> docs = new TreeMap<>();
    private final List<Section> sections = new ArrayList<>();
    private final Map<String, Integer> documentFrequency = new HashMap<>();
    private double averageLength;

    public AiKnowledge() {
        this(new PathMatchingResourcePatternResolver());
    }

    AiKnowledge(PathMatchingResourcePatternResolver resolver) {
        load(resolver);
    }

    /** Builds an index from text, for tests and tools. */
    static AiKnowledge of(Map<String, String> files) {
        AiKnowledge knowledge = new AiKnowledge(List.of());
        files.forEach(knowledge::add);
        knowledge.finish();
        return knowledge;
    }

    private AiKnowledge(List<String> ignored) {
    }

    private void load(PathMatchingResourcePatternResolver resolver) {
        for (String pattern : List.of("classpath*:" + ROOT + "**/*.md", "classpath*:" + ROOT + "**/*.mdx")) {
            Resource[] resources;
            try {
                resources = resolver.getResources(pattern);
            } catch (IOException exception) {
                log.warn("Assistant knowledge could not be listed for {}: {}", pattern, exception.getMessage());
                continue;
            }
            for (Resource resource : resources) {
                try (InputStream in = resource.getInputStream()) {
                    String url = resource.getURL().toString();
                    int at = url.lastIndexOf(ROOT);
                    if (at < 0) continue;
                    add(url.substring(at + ROOT.length()), new String(in.readAllBytes(), StandardCharsets.UTF_8));
                } catch (IOException exception) {
                    log.warn("Assistant knowledge file skipped: {}", exception.getMessage());
                }
            }
        }
        finish();
        if (docs.isEmpty()) {
            log.warn("No assistant knowledge found under classpath:{}. The assistant will rely on live metadata only.", ROOT);
        } else {
            log.info("Assistant knowledge: {} files, {} sections.", docs.size(), sections.size());
        }
        PRIMER.stream().filter(path -> !docs.containsKey(path)).forEach(path -> log.warn(
                "Assistant knowledge is missing {}. Install Desk dependencies (npm ci in baobab-client) before building the server.",
                path));
    }

    private void add(String path, String raw) {
        if (docs.containsKey(path)) return;
        Map<String, String> meta = new HashMap<>();
        String body = raw;
        Matcher front = FRONT_MATTER.matcher(raw);
        if (front.find()) {
            for (String line : front.group(1).split("\\r?\\n")) {
                int colon = line.indexOf(':');
                if (colon > 0 && !line.startsWith(" ")) {
                    meta.put(line.substring(0, colon).trim(), unquote(line.substring(colon + 1).trim()));
                }
            }
            body = raw.substring(front.end());
        }
        String title = Optional.ofNullable(meta.get("title")).or(() -> Optional.ofNullable(meta.get("name")))
                .orElseGet(() -> firstHeading(raw, path));
        String source = path.contains("/") ? path.substring(0, path.indexOf('/')) : path;
        Doc doc = new Doc(path, source, title, meta.getOrDefault("description", ""), body);
        docs.put(path, doc);
        split(doc);
    }

    private void split(Doc doc) {
        String heading = doc.title();
        StringBuilder text = new StringBuilder();
        boolean fence = false;
        for (String line : doc.text().split("\\r?\\n", -1)) {
            if (line.trim().startsWith("```")) fence = !fence;
            if (!fence && line.matches("#{1,3} .*")) {
                section(doc, heading, text);
                heading = line.replaceFirst("#+ ", "").trim();
                text = new StringBuilder();
            }
            text.append(line).append('\n');
        }
        section(doc, heading, text);
    }

    private void section(Doc doc, String heading, StringBuilder text) {
        if (text.toString().isBlank()) return;
        Map<String, Integer> terms = new HashMap<>();
        int length = 0;
        String searchable = doc.title() + " " + heading + " " + heading + " " + doc.description() + " " + text;
        for (String term : terms(searchable)) {
            terms.merge(term, 1, Integer::sum);
            length++;
        }
        sections.add(new Section(doc, heading, text.toString(), terms, length));
    }

    private void finish() {
        documentFrequency.clear();
        long total = 0;
        for (Section section : sections) {
            section.terms().keySet().forEach(term -> documentFrequency.merge(term, 1, Integer::sum));
            total += section.length();
        }
        averageLength = sections.isEmpty() ? 1 : (double) total / sections.size();
    }

    /** The files whose full text goes into every request: Baobab's and vant-flow's entry skills. */
    public String primer() {
        StringBuilder primer = new StringBuilder();
        for (String path : PRIMER) {
            Doc doc = docs.get(path);
            if (doc != null) primer.append("<knowledge path=\"").append(path).append("\">\n").append(doc.text().strip()).append("\n</knowledge>\n\n");
        }
        return primer.toString();
    }

    /** One line per file: path, title and description, grouped by source. */
    public String index() {
        StringBuilder index = new StringBuilder();
        String source = null;
        for (Doc doc : docs.values()) {
            if (!doc.source().equals(source)) {
                source = doc.source();
                index.append("\n[").append(source).append("]\n");
            }
            index.append("- ").append(doc.path()).append(": ").append(doc.title());
            if (!doc.description().isBlank()) index.append(". ").append(shorten(doc.description(), 220));
            index.append('\n');
        }
        return index.toString().strip();
    }

    public int size() { return docs.size(); }

    /** The best sections for {@code query}, at most {@code limit}. */
    public List<Hit> search(String query, int limit) {
        List<String> queryTerms = terms(query == null ? "" : query).stream().distinct().toList();
        if (queryTerms.isEmpty()) return List.of();
        int n = sections.size();
        List<Hit> hits = new ArrayList<>();
        for (Section section : sections) {
            double score = 0;
            for (String term : queryTerms) {
                Integer frequency = section.terms().get(term);
                if (frequency == null) continue;
                int df = documentFrequency.getOrDefault(term, 0);
                double idf = Math.log(1 + (n - df + 0.5) / (df + 0.5));
                score += idf * (frequency * 2.2) / (frequency + 1.2 * (0.25 + 0.75 * section.length() / averageLength));
            }
            if (score > 0) hits.add(new Hit(section.doc().path(), section.heading(), shorten(section.text().strip(), 400), score));
        }
        hits.sort(Comparator.comparingDouble(Hit::score).reversed());
        return hits.subList(0, Math.min(limit, hits.size()));
    }

    /**
     * The text of {@code path}, or of its section {@code heading} when given, from {@code offset} and at most
     * {@value #READ_LIMIT} characters.
     */
    public Optional<Map<String, Object>> read(String path, String heading, int offset) {
        Doc doc = docs.get(path);
        if (doc == null) return Optional.empty();
        String text = doc.text();
        if (heading != null && !heading.isBlank()) {
            text = sections.stream().filter(s -> s.doc() == doc && s.heading().equalsIgnoreCase(heading.trim()))
                    .map(Section::text).findFirst().orElse(text);
        }
        int start = Math.max(0, Math.min(offset, text.length()));
        int end = Math.min(text.length(), start + READ_LIMIT);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("path", path);
        result.put("title", doc.title());
        result.put("text", text.substring(start, end));
        if (end < text.length()) result.put("next_offset", end);
        return Optional.of(result);
    }

    static List<String> terms(String text) {
        List<String> terms = new ArrayList<>();
        Matcher matcher = WORD.matcher(text.toLowerCase(Locale.ROOT));
        while (matcher.find()) {
            String term = matcher.group();
            if (!STOP.contains(term)) terms.add(term);
            if (term.contains("_")) for (String part : term.split("_")) if (part.length() > 1 && !STOP.contains(part)) terms.add(part);
        }
        return terms;
    }

    private static String firstHeading(String text, String path) {
        for (String line : text.split("\\r?\\n")) if (line.startsWith("# ")) return line.substring(2).trim();
        return path.substring(path.lastIndexOf('/') + 1);
    }

    private static String unquote(String value) {
        return value.length() > 1 && (value.startsWith("\"") && value.endsWith("\"") || value.startsWith("'") && value.endsWith("'"))
                ? value.substring(1, value.length() - 1) : value;
    }

    private static String shorten(String text, int max) {
        String flat = text.replaceAll("\\s+", " ").trim();
        return flat.length() <= max ? flat : flat.substring(0, max - 1) + "…";
    }
}
