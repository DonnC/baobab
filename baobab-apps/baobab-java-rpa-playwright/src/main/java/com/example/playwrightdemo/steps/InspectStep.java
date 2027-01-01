package com.example.playwrightdemo.steps;

import com.baobab.core.automation.*;
import com.baobab.rpa.WorkflowIdentity;
import com.example.playwrightdemo.browser.BrowserSession;
import java.util.Map;

public final class InspectStep implements AutomationStep {
    private final WorkflowIdentity identity;
    public InspectStep(WorkflowIdentity identity) { this.identity = identity; }
    public String implementation() { return identity.step("inspect"); }
    public StepResult execute(AutomationStepContext ctx) {
        ctx.checkControl();
        var session = ctx.resource(BrowserSession.class);
        if (!session.sessionId().equals(ctx.outputs().get("login").get("sessionId")))
            throw new AutomationValidationException("SESSION_MISMATCH", "Shared session was not reused");
        session.page().reload();
        session.page().locator("a[href='/logout']").waitFor();
        if (!session.page().url().equals(LoginStep.TARGET + "/secure"))
            throw new AutomationValidationException("AUTHENTICATION_LOST", "Authenticated cookie did not survive reload");
        return StepResult.completed("SESSION_VERIFIED", Map.of("sessionId", session.sessionId(), "sharedSession", true));
    }
}
