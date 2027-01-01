package com.example.playwrightdemo.steps;

import com.baobab.core.automation.*;
import com.baobab.rpa.WorkflowIdentity;
import com.microsoft.playwright.BrowserType;
import com.microsoft.playwright.Page;
import com.microsoft.playwright.Playwright;
import com.microsoft.playwright.PlaywrightException;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Looks up quotes for a Task's subject on a public practice site. A short-lived browser per step is enough here:
 * nothing is signed in, so no exclusive account resource is needed.
 */
public final class ResearchStep implements AutomationStep {
    static final String SITE = "https://quotes.toscrape.com/tag/%s/";
    static final String FALLBACK = "inspirational";
    private final WorkflowIdentity identity;

    public ResearchStep(WorkflowIdentity identity) { this.identity = identity; }

    public String implementation() { return identity.step("research"); }

    public StepResult execute(AutomationStepContext context) {
        context.checkControl();
        var task = TaskRecords.task(context);
        try (var playwright = Playwright.create();
             var browser = playwright.chromium().launch(new BrowserType.LaunchOptions().setHeadless(true))) {
            var page = browser.newPage();
            // Try the subject's words in order; the first the site knows wins.
            for (String tag : tags(String.valueOf(task.getOrDefault("subject", "")))) {
                context.checkControl();
                List<String> quotes = read(page, tag);
                if (!quotes.isEmpty())
                    return StepResult.completed("FOUND", Map.of("tag", tag, "quotes", quotes, "source", SITE.formatted(tag)));
            }
            throw new AutomationValidationException("NO_QUOTES", "The practice site returned no quotes");
        } catch (PlaywrightException unreachable) {
            // Reading changes nothing on the site, so trying again is safe.
            throw new AutomationTransientException("The practice site could not be read: " + unreachable.getMessage());
        }
    }

    private static List<String> read(Page page, String tag) {
        page.navigate(SITE.formatted(tag));
        return page.locator(".quote .text").allInnerTexts().stream().limit(3).toList();
    }

    /** The first word of the subject that the site may know as a tag. */
    /** Up to three words of the subject worth looking up, then a tag the site always has. */
    public static List<String> tags(String subject) {
        var words = new LinkedHashSet<String>();
        for (String word : subject.toLowerCase(Locale.ROOT).split("[^a-z]+"))
            if (word.length() >= 4 && !Set.of("with", "from", "that", "this", "plan", "task", "make").contains(word) && words.size() < 3) words.add(word);
        words.add(FALLBACK);
        return List.copyOf(words);
    }
}
