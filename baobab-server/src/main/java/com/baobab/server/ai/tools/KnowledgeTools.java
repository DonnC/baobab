package com.baobab.server.ai.tools;

import com.baobab.core.ai.BaobabAiTool;
import com.baobab.core.ai.BaobabAiToolContext;
import com.baobab.core.exception.BaobabNotFoundException;
import com.baobab.server.ai.AiKnowledge;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.List;
import java.util.Map;

import static com.baobab.server.ai.tools.AiSchemas.*;

/** Search and read Baobab, vant-flow and app knowledge. Never asks: it reveals no record data. */
@Configuration
public class KnowledgeTools {

    @Bean
    BaobabAiTool searchKnowledgeTool(AiKnowledge knowledge) {
        return new BaobabAiTool() {
            public String name() { return "search_knowledge"; }
            public String description() {
                return "Search Baobab, vant-flow and installed apps' skills and docs. Use it before answering how to "
                        + "build, configure, script, secure or operate anything, and for best practices. Returns the "
                        + "best sections with their path; read the full text with read_knowledge.";
            }
            public Map<String, Object> inputSchema() {
                return object(List.of("query"), "query", string("Words to look for, e.g. 'section navigation long form'"),
                        "limit", integer("How many sections, 1-10 (default 6)"));
            }
            public Object execute(Map<String, Object> input, BaobabAiToolContext context) {
                return Map.of("results", knowledge.search(requireText(input, "query"), Math.max(1, number(input, "limit", 6, 10))));
            }
        };
    }

    @Bean
    BaobabAiTool readKnowledgeTool(AiKnowledge knowledge) {
        return new BaobabAiTool() {
            public String name() { return "read_knowledge"; }
            public String description() {
                return "Read a knowledge file by its path from the index or search results, optionally one section by "
                        + "its heading. Long files come in parts: pass next_offset as offset to continue.";
            }
            public Map<String, Object> inputSchema() {
                return object(List.of("path"), "path", string("Path, e.g. baobab/skills/baobab-forms/SKILL.md"),
                        "heading", string("Optional section heading"), "offset", integer("Optional character offset"));
            }
            public Object execute(Map<String, Object> input, BaobabAiToolContext context) {
                String path = requireText(input, "path");
                return knowledge.read(path, text(input, "heading"), number(input, "offset", 0, Integer.MAX_VALUE))
                        .orElseThrow(() -> new BaobabNotFoundException("Knowledge", path));
            }
        };
    }
}
