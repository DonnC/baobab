package com.example.botsdemo.ai;

import static org.assertj.core.api.Assertions.assertThat;

import com.microsoft.playwright.Browser;
import com.microsoft.playwright.BrowserType;
import com.microsoft.playwright.Page;
import com.microsoft.playwright.Playwright;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** The tools the model gets, on a small page in a real headless browser: no network and no model. */
class PageToolsTest {
    private static final String FORM = """
            <label for="user">User</label><input id="user">
            <label for="password">Password</label><input id="password" type="password">
            <button id="sign-in" onclick="document.getElementById('out').textContent = document.getElementById('password').value">Sign in</button>
            <input id="hidden" style="display:none"><p id="out"></p>""";

    private static Playwright playwright;
    private static Browser browser;
    private Page page;
    private final List<String> seen = new ArrayList<>();

    @BeforeAll
    static void open() {
        playwright = Playwright.create();
        browser = playwright.chromium().launch(new BrowserType.LaunchOptions().setHeadless(true));
    }

    @AfterAll
    static void close() {
        browser.close();
        playwright.close();
    }

    @BeforeEach
    void page() {
        page = browser.newPage();
        page.setContent(FORM);
    }

    @Test
    void theModelSeesThePageButNeverTheSecretItFillsIn() {
        PageTools tools = new PageTools(page, Map.of("password", "s3cret"), 10, (move, line) -> seen.add(line));

        assertThat(tools.look()).contains("field id=user \"User\"", "password id=password", "button id=sign-in").doesNotContain("hidden");
        tools.fill("password", "{{password}}");
        tools.click("sign-in");

        assertThat(page.textContent("#out")).isEqualTo("s3cret");
        assertThat(tools.look()).contains("password id=password \"Password\" value=\"(filled)\"");
        assertThat(String.join("\n", tools.moves())).contains("{{password}}").doesNotContain("s3cret");
        assertThat(seen).hasSize(2);
    }

    @Test
    void refusesWhatIsNotThereOrNotRightAndStopsAtTheLimit() {
        PageTools tools = new PageTools(page, Map.of(), 7, (move, line) -> seen.add(line));

        assertThat(tools.click("delete-all")).startsWith("Not done: no visible delete-all");
        assertThat(tools.fill("hidden", "x")).startsWith("Not done: no visible hidden");
        assertThat(tools.click("user")).contains("user is not a button");
        assertThat(tools.fill("sign-in", "x")).contains("sign-in is a button");
        assertThat(tools.fill("#user, #password", "x")).contains("no such element");
        assertThat(seen).isEmpty();

        // Refused moves count too, so a model that keeps guessing is stopped as well.
        tools.fill("user", "demo");
        tools.fill("user", "demo");
        assertThat(seen).hasSize(2);
        assertThat(tools.fill("user", "again")).startsWith("Stop:");
    }
}
