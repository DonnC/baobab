package com.baobab.server.ai.tools;

import com.baobab.core.ai.BaobabAiApproval;
import com.baobab.core.ai.BaobabAiTool;
import com.baobab.core.ai.BaobabAiToolContext;
import com.baobab.core.document.BaobabDocument;
import com.baobab.core.exception.BaobabValidationException;
import com.baobab.core.metadata.BResourceDefinition;
import com.baobab.core.metadata.BResourceRegistry;
import com.baobab.core.tree.BaobabTrees;
import com.baobab.server.api.RecordTitle;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static com.baobab.server.ai.tools.AiSchemas.*;

/**
 * The assistant's view of any tree (units, categories, accounts): where a record sits and what is directly under it,
 * one page at a time, as the user may see it. Everything under a record, at any level, is a search_records filter:
 * {@code ["name", "descendant of", "<name>"]}, or on a Link to a tree, {@code ["unit", "descendant of or self", "<name>"]}.
 */
@Configuration
public class TreeTools {

    private static final int MAX_CHILDREN = 50;

    @Bean
    BaobabAiTool browseTreeTool(AiRecords records, BaobabTrees trees, BResourceRegistry registry) {
        return new BaobabAiTool() {
            public String name() { return "browse_tree"; }
            public String description() {
                return "For a document type shown as a tree (describe_document_type says so): the path above a record "
                        + "(top first) and the records directly under it, with whether each is a group and how many records "
                        + "it holds. Without a name, the top of the tree. At most 50 children per call; use offset for more. "
                        + "To find or count everything under a record at any level, use search_records or count_records with "
                        + "[\"name\", \"descendant of\", name], or on a Link field to a tree [field, \"descendant of or self\", name].";
            }
            public Map<String, Object> inputSchema() {
                return object(List.of("document_type"), "document_type", string("Document type name"),
                        "name", string("The record to look under; empty for the top of the tree"),
                        "offset", integer("Skip this many children"));
            }
            public BaobabAiApproval approval(Map<String, Object> input, BaobabAiToolContext context) {
                String type = requireText(input, "document_type");
                String name = text(input, "name");
                return BaobabAiApproval.read(type, "Read the " + type + " tree" + (name == null ? "" : " under " + name));
            }
            public Object execute(Map<String, Object> input, BaobabAiToolContext context) {
                String type = records.requireReadable(requireText(input, "document_type"));
                BResourceDefinition definition = registry.getRequired(type);
                if (!definition.isTree()) throw new BaobabValidationException(type + " is not shown as a tree.");
                BaobabTrees.Tree tree = trees.of(type);
                String name = text(input, "name");
                int offset = number(input, "offset", 0, 100_000);
                List<BaobabDocument> children = name == null ? tree.roots(MAX_CHILDREN, offset) : tree.children(name, MAX_CHILDREN, offset);
                Map<String, Long> counts = tree.childCounts(children.stream().map(child -> String.valueOf(child.getId())).toList());
                String groupField = definition.tree().groupField();
                List<Map<String, Object>> rows = new ArrayList<>();
                for (BaobabDocument child : children) {
                    Map<String, Object> view = records.view(type, child);
                    Map<String, Object> row = new LinkedHashMap<>();
                    row.put("name", child.getName());
                    row.put("title", RecordTitle.of(definition, view));
                    if (groupField != null) row.put("group", Boolean.TRUE.equals(child.fieldValue(groupField)) || "1".equals(String.valueOf(child.fieldValue(groupField))));
                    row.put("children", counts.getOrDefault(String.valueOf(child.getId()), 0L));
                    rows.add(row);
                }
                Map<String, Object> result = new LinkedHashMap<>();
                if (name != null) result.put("path", tree.ancestors(name).stream().map(BaobabTrees.Ancestor::name).toList());
                result.put("children", rows);
                result.put("more", children.size() == MAX_CHILDREN);
                return result;
            }
        };
    }
}
