package com.example.playwrightdemo.browser;

import com.microsoft.playwright.*;

/** Thread-affine live state; only sessionId may be checkpointed. */
public record BrowserSession(Playwright playwright, Browser browser, BrowserContext context, Page page, String sessionId) {
    public void close() {
        try { context.close(); }
        finally {
            try { browser.close(); }
            finally { playwright.close(); }
        }
    }
}
