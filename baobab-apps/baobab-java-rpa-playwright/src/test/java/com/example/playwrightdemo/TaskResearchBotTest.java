package com.example.playwrightdemo;

import com.example.playwrightdemo.automation.TaskResearchBot;
import com.example.playwrightdemo.steps.ResearchStep;
import java.util.List;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TaskResearchBotTest {
    @Test void declaresTheTasksItWorksOnAndWhenItStarts() {
        var bot = new TaskResearchBot().taskResearch();
        assertEquals("task-research", bot.name());
        assertEquals(Set.of("Task"), bot.documents());
        var trigger = bot.triggers().get(0);
        assertEquals("document", trigger.on());
        assertEquals(Map.of("priority", "High"), trigger.when());
        assertEquals(2, bot.nodes().get("research").options().retries(), "reading a public site may be retried");
        assertEquals(0, bot.nodes().get("report").options().retries(), "writing a comment is never retried blindly");
        assertTrue(bot.nodes().get("research").implementation().startsWith("task-research.research@"));
    }

    @Test void picksASearchTagFromTheSubject() {
        assertEquals(List.of("inspirational"), ResearchStep.tags("Fix it"));
        assertEquals(List.of("friendship", "workshop", "inspirational"), ResearchStep.tags("Plan a friendship workshop"));
    }
}
