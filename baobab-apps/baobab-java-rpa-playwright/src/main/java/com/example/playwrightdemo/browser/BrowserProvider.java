package com.example.playwrightdemo.browser;

import com.baobab.core.automation.AutomationResourceProvider;
import com.baobab.core.automation.AutomationException;
import com.baobab.core.automation.AutomationValidationException;
import com.microsoft.playwright.*;
import java.nio.file.Path;
import java.util.UUID;

public class BrowserProvider implements AutomationResourceProvider {
    // Both reference bots use this same published test account, so they share one exclusive account key.
    public static final String KEY = "browser-demo-public-site";
    public String key() { return KEY; }

    public Object acquire() {
        Playwright playwright = Playwright.create();
        try {
            String kind = System.getProperty("baobab.rpa.java-rpa-playwright.browser", "chromium");
            BrowserType type = switch (kind) {
                case "chromium" -> playwright.chromium();
                case "firefox" -> playwright.firefox();
                case "webkit" -> playwright.webkit();
                default -> throw new AutomationValidationException("INVALID_BROWSER", "Browser must be chromium, firefox or webkit");
            };
            var options = new BrowserType.LaunchOptions().setHeadless(Boolean.parseBoolean(
                System.getProperty("baobab.rpa.java-rpa-playwright.headless", "true")));
            String executable = System.getProperty("baobab.rpa.java-rpa-playwright.executable");
            if (executable != null && !executable.isBlank()) options.setExecutablePath(Path.of(executable));
            Browser browser = type.launch(options);
            BrowserContext context = browser.newContext();
            context.setDefaultTimeout(15_000);
            context.setDefaultNavigationTimeout(30_000);
            return new BrowserSession(playwright, browser, context, context.newPage(), UUID.randomUUID().toString());
        } catch (RuntimeException failure) {
            playwright.close();
            throw failure;
        }
    }

    public void ensureValid(Object resource) {
        var session = (BrowserSession) resource;
        if (!session.browser().isConnected() || session.page().isClosed())
            throw new AutomationException("BROWSER_DISCONNECTED", "Browser disconnected; do not assume effects or cleanup", AutomationException.Effect.UNKNOWN);
    }

    public void release(Object resource) { ((BrowserSession) resource).close(); }
}
