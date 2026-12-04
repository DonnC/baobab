package com.example.playwrightdemo.automation;

import com.baobab.core.automation.AutomationDefinition;
import com.baobab.rpa.WorkflowIdentity;
import com.example.playwrightdemo.steps.ReportStep;
import com.example.playwrightdemo.steps.ResearchStep;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * A second bot in the same app, working with another app's documents. It declares that it works on Tasks, so
 * Desk offers it on every Task, and a trigger starts it when a Task becomes high priority. Until the Task app is
 * installed it is listed without any of that, and does nothing on its own.
 */
@Configuration("playwright-demoTaskResearch")
@ConditionalOnProperty(name = "baobab.automation.enabled", havingValue = "true")
public class TaskResearchBot {
    private final WorkflowIdentity identity = WorkflowIdentity.forApp(TaskResearchBot.class).named("task-research");

    @Bean("playwright-demoTaskResearchWorkflow") public AutomationDefinition taskResearch() {
        // Reading the site is safe to repeat, so the research step may retry twice on a network hiccup.
        var retryReads = new AutomationDefinition.Options(Set.of(), Set.of("quotes"), 2, 5);
        return new AutomationDefinition(identity.name(), identity.version(), "research", Map.of(
                "research", new AutomationDefinition.Node(identity.step("research"), Map.of("FOUND", "report"), null, retryReads),
                "report", new AutomationDefinition.Node(identity.step("report"), Map.of("REPORTED", "done"))),
                Set.of("done"), Set.of(), "Research a task", "Looks up quotes for a Task's subject on a public practice site and comments them on the Task.",
                Set.of("Task"), List.of(new AutomationDefinition.Trigger("document", "Task", Set.of("insert", "update"),
                        Map.of("priority", "High"), 0, 0, null)));
    }

    @Bean("playwright-demoResearchStep") public ResearchStep research() { return new ResearchStep(identity); }
    @Bean("playwright-demoReportStep") public ReportStep report() { return new ReportStep(identity); }
}
