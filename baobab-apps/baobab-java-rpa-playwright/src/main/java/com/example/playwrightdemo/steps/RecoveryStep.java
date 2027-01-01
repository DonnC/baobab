package com.example.playwrightdemo.steps;

import com.baobab.core.automation.*;
import com.baobab.rpa.WorkflowIdentity;
import java.util.Map;

public final class RecoveryStep implements AutomationStep {
    private final WorkflowIdentity identity;
    public RecoveryStep(WorkflowIdentity identity) { this.identity = identity; }
    public String implementation() { return identity.step("recovery"); }
    public StepResult execute(AutomationStepContext ctx) {
        ctx.checkControl();
        if (Boolean.parseBoolean(ctx.input().getOrDefault("simulateUncertain", true).toString())) {
            ctx.saveCheckpoint(Map.of("stage", "simulated_uncertainty", "externalWrites", false, "sessionClosed", true));
            return StepResult.failed("DEMO_UNCERTAIN", "unknown");
        }
        return StepResult.completed("VERIFIED", Map.of("externalWrites", false));
    }
}
