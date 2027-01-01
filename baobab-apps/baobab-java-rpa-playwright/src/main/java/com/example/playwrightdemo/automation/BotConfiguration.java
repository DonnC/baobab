package com.example.playwrightdemo.automation;

import com.baobab.core.automation.*;
import com.baobab.rpa.WorkflowIdentity;
import com.example.playwrightdemo.browser.BrowserProvider;
import com.example.playwrightdemo.steps.*;
import org.springframework.context.annotation.*;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import java.time.Clock;
import java.util.*;

@Configuration("playwright-demoAutomation")
@ConditionalOnProperty(name = "baobab.automation.enabled", havingValue = "true")
public class BotConfiguration {
    private final WorkflowIdentity identity = WorkflowIdentity.forApp(BotConfiguration.class);
    @Bean("playwright-demoWorkflow") public AutomationDefinition workflow() {
        return new AutomationDefinition(identity.name(), identity.version(), "login", Map.of(
            "login", new AutomationDefinition.Node(identity.step("login"), Map.of("SIGNED_IN", "inspect"), BrowserProvider.KEY),
            "inspect", new AutomationDefinition.Node(identity.step("inspect"), Map.of("SESSION_VERIFIED", "review"), BrowserProvider.KEY),
            "review", new AutomationDefinition.Node(identity.step("review"), Map.of("REVIEWED", "recovery")),
            "recovery", new AutomationDefinition.Node(identity.step("recovery"), Map.of("VERIFIED", "done"))
        ), Set.of("done"));
    }
    @Bean("playwright-demoBrowser") public BrowserProvider browser() { return new BrowserProvider(); }
    @Bean("playwright-demoLogin") public LoginStep login() { return new LoginStep(identity); }
    @Bean("playwright-demoInspect") public InspectStep inspect() { return new InspectStep(identity); }
    @Bean("playwright-demoReview") public ReviewStep review() { return new ReviewStep(Clock.systemUTC(), identity); }
    @Bean("playwright-demoRecovery") public RecoveryStep recovery() { return new RecoveryStep(identity); }
}
