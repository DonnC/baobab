package com.example.botsdemo.browser;

import com.baobab.core.bot.BotResource;
import com.baobab.core.bot.BotRun;
import com.microsoft.playwright.Browser;
import com.microsoft.playwright.BrowserType;
import com.microsoft.playwright.Page;
import com.microsoft.playwright.Playwright;
import org.springframework.stereotype.Component;

/**
 * A Playwright browser for one run, opened on first use and closed when the run ends or parks. Which browser and
 * whether it shows a window come from the Bot's Browser and Headless settings.
 */
@Component
public class PlaywrightBrowser implements BotResource<PlaywrightBrowser.Session> {
    public static final String NAME = "playwright";

    /** The objects Playwright needs to be closed together. */
    public record Session(Playwright playwright, Browser browser, Page page) {}

    @Override
    public String name() {
        return NAME;
    }

    @Override
    public Session open(BotRun run) {
        Playwright playwright = Playwright.create();
        try {
            String browser = run.settings().browser() == null ? "" : run.settings().browser();
            BrowserType type = browser.startsWith("Firefox") ? playwright.firefox()
                    : browser.startsWith("Safari") ? playwright.webkit() : playwright.chromium();
            Browser opened = type.launch(new BrowserType.LaunchOptions().setHeadless(run.settings().headless()));
            Page page = opened.newPage();
            page.setDefaultTimeout(15_000);
            return new Session(playwright, opened, page);
        } catch (RuntimeException failure) {
            playwright.close();
            throw failure;
        }
    }

    @Override
    public boolean stillValid(Session session) {
        return session.browser().isConnected() && !session.page().isClosed();
    }

    @Override
    public void close(Session session) {
        session.playwright().close();
    }
}
