package com.baobab.server.tree;

import com.baobab.core.Baobab;
import com.baobab.core.document.BaobabDocument;
import com.baobab.core.exception.BaobabValidationException;
import com.baobab.core.metadata.BResourceDefinition;
import com.baobab.core.metadata.BResourceRegistry;
import com.baobab.core.security.BaobabReadableRecords;
import com.baobab.core.tree.BaobabTreeColumn;
import com.baobab.core.tree.BaobabTrees;
import com.baobab.core.utils.BaobabUuidUtils;
import com.baobab.server.api.RecordTitle;
import java.util.Objects;
import java.util.Optional;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Reads a tree view needs beside the ordinary list API, which already lists children ({@code [parent, "=", id]}),
 * top records ({@code [parent, "is", "not set"]}) and branches ({@code [name, "descendant of", X]}). Every answer
 * holds only records the caller may read; hidden records are left out, never named.
 */
@RestController
@RequestMapping("/api/core/document/{documentType}/tree")
public class BaobabTreeController {
    private final BaobabTrees trees;
    private final BaobabReadableRecords readable;
    private final BResourceRegistry registry;

    private final List<BaobabTreeColumn> columns;

    public BaobabTreeController(BaobabTrees trees, BaobabReadableRecords readable, BResourceRegistry registry,
                                ObjectProvider<BaobabTreeColumn> columns) {
        this.trees = trees;
        this.readable = readable;
        this.registry = registry;
        this.columns = columns.orderedStream().toList();
    }

    /**
     * Columns apps add to this tree, with their values for up to 200 records on screen: {@code {"columns": [{key,
     * label}], "values": {key: {id: value}}}}. Only ids the caller can read are passed on.
     */
    @GetMapping("/columns")
    public Map<String, Object> columns(@PathVariable String documentType, @RequestParam(required = false) List<String> ids) {
        registry.getRequired(documentType);
        List<BaobabTreeColumn> mine = columns.stream()
                .filter(column -> documentType.equals(column.documentType()) && column.visible()).toList();
        List<String> wanted = ids == null ? List.of() : ids;
        if (wanted.size() > BaobabTrees.MAX_PAGE) {
            throw new BaobabValidationException("Ask for at most " + BaobabTrees.MAX_PAGE + " records at a time.");
        }
        List<UUID> parsed = wanted.stream().map(BaobabUuidUtils::parseUuid).flatMap(Optional::stream).distinct().toList();
        List<String> readableIds = mine.isEmpty() || parsed.isEmpty() ? List.of()
                : readable.of(documentType).load(parsed).keySet().stream().map(String::valueOf).toList();
        List<Map<String, Object>> heads = new ArrayList<>();
        Map<String, Object> values = new LinkedHashMap<>();
        for (BaobabTreeColumn column : mine) {
            Map<String, Object> head = new LinkedHashMap<>(Map.of("key", column.key(), "label", column.label()));
            if (column.listDocumentType() != null && column.listField() != null
                    && Baobab.can(column.listDocumentType(), "READ")) {
                head.put("list", Map.of("document_type", column.listDocumentType(), "field", column.listField(),
                        "filters", column.listFilters()));
            }
            heads.add(head);
            values.put(column.key(), readableIds.isEmpty() ? Map.of() : column.values(readableIds));
        }
        return Map.of("columns", heads, "values", values);
    }

    /** The readable records above one record, top first, with their titles: for breadcrumbs and "show in tree". */
    @GetMapping("/ancestors")
    public List<Map<String, Object>> ancestors(@PathVariable String documentType, @RequestParam String name) {
        List<BaobabTrees.Ancestor> above = trees.of(documentType).ancestors(name);
        return titled(documentType, above.stream().map(ancestor -> BaobabUuidUtils.toUuid(ancestor.id())).toList());
    }

    /** The paths of up to {@value #MAX_PATHS} records, for showing where each sits, such as in a link picker. */
    @PostMapping("/paths")
    public Map<String, List<Map<String, Object>>> paths(@PathVariable String documentType, @RequestBody List<String> names) {
        if (names.size() > MAX_PATHS) {
            throw new BaobabValidationException("Ask for at most " + MAX_PATHS + " paths at a time.");
        }
        Map<String, List<BaobabTrees.Ancestor>> found = trees.of(documentType).paths(names);
        List<UUID> all = found.values().stream().flatMap(List::stream).map(ancestor -> BaobabUuidUtils.toUuid(ancestor.id()))
                .distinct().toList();
        Map<UUID, Map<String, Object>> titles = new LinkedHashMap<>();
        titled(documentType, all).forEach(row -> titles.put(UUID.fromString(String.valueOf(row.get("id"))), row));
        Map<String, List<Map<String, Object>>> paths = new LinkedHashMap<>();
        found.forEach((name, above) -> paths.put(name, above.stream().map(ancestor -> titles.get(BaobabUuidUtils.toUuid(ancestor.id())))
                .filter(Objects::nonNull).toList()));
        return paths;
    }

    /**
     * Sets every record's place again from its parent, in the background, after parents were changed outside Baobab
     * (a database tool, a script). Needs permission to design the document type.
     */
    @PostMapping("/rebuild")
    public Map<String, Object> rebuild(@PathVariable String documentType) {
        trees.of(documentType).rebuild();
        return Map.of("started", true);
    }

    static final int MAX_PATHS = 50;

    /** How many readable records sit directly under each of these ids (at most 200); ids with none are left out. */
    @GetMapping("/child-counts")
    public Map<String, Long> childCounts(@PathVariable String documentType, @RequestParam List<String> ids) {
        if (ids.size() > BaobabTrees.MAX_PAGE) {
            throw new BaobabValidationException("Ask for at most " + BaobabTrees.MAX_PAGE + " counts at a time.");
        }
        return trees.of(documentType).childCounts(ids);
    }

    /** Ids of readable records whose parent the caller cannot read, which a tree view shows as top records. */
    @GetMapping("/under-hidden")
    public List<String> underHidden(@PathVariable String documentType, @RequestParam(defaultValue = "50") int limit) {
        return trees.of(documentType).underHiddenRecords(limit).stream().map(BaobabDocument::getId)
                .map(String::valueOf).toList();
    }

    private List<Map<String, Object>> titled(String documentType, List<UUID> ids) {
        if (ids.isEmpty()) return List.of();
        BResourceDefinition definition = registry.getRequired(documentType);
        Map<UUID, Map<String, Object>> loaded = readable.of(documentType).load(ids);
        List<Map<String, Object>> rows = new ArrayList<>();
        ids.forEach(id -> {
            Map<String, Object> payload = loaded.get(id);
            if (payload == null) return;
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("id", id.toString());
            row.put("name", payload.get("name"));
            row.put("title", RecordTitle.of(definition, payload));
            rows.add(row);
        });
        return rows;
    }
}
