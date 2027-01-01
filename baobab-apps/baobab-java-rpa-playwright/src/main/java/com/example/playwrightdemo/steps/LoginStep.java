package com.example.playwrightdemo.steps;

import com.baobab.core.automation.*;
import com.baobab.rpa.WorkflowIdentity;
import com.example.playwrightdemo.browser.BrowserSession;
import java.util.Map;

public final class LoginStep implements AutomationStep {
    private final WorkflowIdentity identity;
    public LoginStep(WorkflowIdentity identity) { this.identity = identity; }
    public static final String TARGET = "https://the-internet.herokuapp.com";
    public String implementation() { return identity.step("login"); }
    public StepResult execute(AutomationStepContext ctx) {
        ctx.checkControl();
        var session = ctx.resource(BrowserSession.class);
        var page = session.page();
        page.navigate(TARGET + "/login");
        page.locator("#username").fill("tomsmith");
        page.locator("#password").fill("SuperSecretPassword!");
        page.locator("#login button[type=submit]").click();
        page.waitForURL(TARGET + "/secure");
        if (!page.locator("#flash").innerText().contains("You logged into a secure area!"))
            throw new AutomationValidationException("LOGIN_NOT_CONFIRMED", "Read-only login check did not confirm authentication");
        var output = Map.<String, Object>of("sessionId", session.sessionId(), "authenticated", true, "url", page.url());
        ctx.saveCheckpoint(output);
        return StepResult.completed("SIGNED_IN", output);
    }
}
