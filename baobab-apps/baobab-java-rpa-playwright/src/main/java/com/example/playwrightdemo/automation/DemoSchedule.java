package com.example.playwrightdemo.automation;

import com.baobab.core.automation.*;
import org.springframework.beans.factory.annotation.*;
import org.springframework.context.annotation.*;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import java.time.Instant;

/** Opt-in: source installation alone must not repeatedly visit a public test site. */
@Configuration("playwright-demoScheduleConfiguration")
@ConditionalOnProperty(name = {"baobab.automation.enabled", "baobab.rpa.java-rpa-playwright.schedule-enabled"}, havingValue = "true")
public class DemoSchedule {
    @Bean("playwright-demoSchedule") public AutomationSchedule schedule(
            @Qualifier("playwright-demoWorkflow") AutomationDefinition workflow,
            @Value("${baobab.rpa.java-rpa-playwright.tenant:default}") String tenant,
            @Value("${baobab.rpa.java-rpa-playwright.actor}") String actor,
            @Value("${baobab.rpa.java-rpa-playwright.first-at}") String firstAt,
            @Value("${baobab.rpa.java-rpa-playwright.interval-seconds:3600}") long interval) {
        return new AutomationSchedule("playwright-demo-hourly", tenant, actor, workflow,
            Instant.parse(firstAt), interval, AutomationSchedule.Overlap.SKIP, AutomationSchedule.CatchUp.LATEST);
    }
}
