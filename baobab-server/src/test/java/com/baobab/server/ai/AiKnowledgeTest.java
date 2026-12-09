package com.baobab.server.ai;

import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** Knowledge is indexed from front matter and headings, searched by relevance, and read in parts. */
class AiKnowledgeTest {
    private final AiKnowledge knowledge = AiKnowledge.of(Map.of(
            "baobab/skills/baobab/SKILL.md", "---\nname: baobab\ndescription: Start here for Baobab.\n---\n# Baobab\nDocuments, apps and Desk.\n",
            "baobab/skills/baobab-forms/SKILL.md", "---\nname: baobab-forms\ndescription: Lay out and script Desk forms.\n---\n# Forms\n"
                    + "## Long forms\nTurn on section navigation, or split the form into steps.\n## Buttons\nUse frm.add_custom_button.\n",
            "vant-flow/SKILL.md", "---\nname: vant-flow\ndescription: The form engine.\n---\nRender with vf-renderer.\n",
            "hr/leave.md", "# Leave rules\nAnnual leave is 20 days.\n"));

    @Test
    void thePrimerHoldsTheEntrySkillsAndTheIndexListsEveryFile() {
        assertThat(knowledge.primer()).contains("Documents, apps and Desk.").contains("Render with vf-renderer.").doesNotContain("Long forms");
        assertThat(knowledge.index()).contains("[baobab]").contains("baobab/skills/baobab-forms/SKILL.md: baobab-forms. Lay out and script Desk forms.")
                .contains("[hr]").contains("hr/leave.md: Leave rules");
    }

    @Test
    void searchFindsTheRightSectionAndReadReturnsIt() {
        assertThat(knowledge.search("my form is very long, section navigation?", 3)).first()
                .satisfies(hit -> {
                    assertThat(hit.path()).isEqualTo("baobab/skills/baobab-forms/SKILL.md");
                    assertThat(hit.heading()).isEqualTo("Long forms");
                });
        assertThat(knowledge.search("annual leave days", 1)).first().extracting(AiKnowledge.Hit::path).isEqualTo("hr/leave.md");
        assertThat(knowledge.read("baobab/skills/baobab-forms/SKILL.md", "Buttons", 0)).get()
                .satisfies(read -> assertThat(read.get("text").toString()).contains("frm.add_custom_button").doesNotContain("section navigation"));
        assertThat(knowledge.read("missing.md", null, 0)).isEmpty();
    }

    @Test
    void theRealKnowledgePackIsOnTheClasspath() {
        AiKnowledge packaged = new AiKnowledge();
        assertThat(packaged.size()).isGreaterThan(20);
        // The vant-flow skill is packaged from Desk's node_modules, so a server-only build may not have it.
        assertThat(packaged.primer()).contains("baobab/skills/baobab/SKILL.md");
        assertThat(packaged.search("section navigator long form", 5)).isNotEmpty();
    }
}
