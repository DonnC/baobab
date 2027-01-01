package com.example.playwrightdemo.steps;

import com.baobab.core.automation.*;
import com.baobab.rpa.WorkflowIdentity;
import java.time.Clock;
import java.util.Map;

public final class ReviewStep implements AutomationStep {
    private final Clock clock;
    private final WorkflowIdentity identity;
    public ReviewStep(Clock clock, WorkflowIdentity identity) { this.clock = clock; this.identity = identity; }
    public String implementation() { return identity.step("review"); }
    public StepResult execute(AutomationStepContext ctx) {
        ctx.checkControl();
        if ("review_wait".equals(ctx.checkpoint().get("stage")))
            return StepResult.completed("REVIEWED", Map.of("reviewed", true));
        int seconds = Integer.parseInt(ctx.input().getOrDefault("reviewSeconds", 45).toString());
        if (seconds < 5 || seconds > 300) return StepResult.failed("INVALID_REVIEW_SECONDS", "none");
        String wakeAt = clock.instant().plusSeconds(seconds).toString();
        ctx.saveCheckpoint(Map.of("stage", "review_wait", "wakeAt", wakeAt));
        return StepResult.waitFor(null, wakeAt);
    }
}
