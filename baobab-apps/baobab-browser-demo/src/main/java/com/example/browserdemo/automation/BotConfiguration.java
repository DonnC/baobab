package com.example.browserdemo.automation;

import com.baobab.core.automation.*;
import org.springframework.context.annotation.*;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import java.util.*;

@Configuration("browser-demoAutomation")
@ConditionalOnProperty(name = "baobab.automation.enabled", havingValue = "true")
public class BotConfiguration {
    @Bean("browser-demoWorkflow") AutomationDefinition botWorkflow() {
        Map<String, AutomationDefinition.Node> nodes = new LinkedHashMap<>();
        nodes.put("login", new AutomationDefinition.Node("browser-demo.login@1", Map.of("SIGNED_IN", "inspect"), "browser-demo-public-site"));
        nodes.put("inspect", new AutomationDefinition.Node("browser-demo.inspect@1", Map.of("SESSION_VERIFIED", "review"), "browser-demo-public-site"));
        nodes.put("review", new AutomationDefinition.Node("browser-demo.review@1", Map.of("REVIEWED", "recovery")));
        nodes.put("recovery", new AutomationDefinition.Node("browser-demo.recovery@1", Map.of("VERIFIED", "finish")));
        nodes.put("finish", new AutomationDefinition.Node("browser-demo.finish@1", Map.of("DONE", "done")));
        return new AutomationDefinition("browser-demo", "1", "login", nodes, Set.of("done"));
    }

    @Bean("browser-demoWorkerGrant") AutomationWorkerGrant botWorkerGrant(
            @org.springframework.beans.factory.annotation.Value("${baobab.rpa.browser-demo.tenant:default}") String tenant,
            @org.springframework.beans.factory.annotation.Value("${baobab.rpa.browser-demo.principal:browser-demo-worker}") String principal) {
        return new AutomationWorkerGrant(tenant, principal, Set.of("browser-demo.login@1", "browser-demo.inspect@1",
            "browser-demo.review@1", "browser-demo.recovery@1", "browser-demo.finish@1"), "python");
    }
}
