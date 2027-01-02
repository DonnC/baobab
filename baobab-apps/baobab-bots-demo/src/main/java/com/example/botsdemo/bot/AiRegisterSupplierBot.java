package com.example.botsdemo.bot;

import com.baobab.core.Baobab;
import com.baobab.core.bot.BaobabBot;
import com.baobab.core.bot.Bot;
import com.baobab.core.bot.BotRun;
import com.baobab.core.bot.BotRunView;
import com.baobab.core.exception.BaobabBotException;
import com.example.botsdemo.ai.PageTools;
import com.example.botsdemo.browser.PlaywrightBrowser;
import com.example.botsdemo.document.SupplierRequest;
import com.example.botsdemo.registry.Registrations;
import com.example.botsdemo.registry.RegistrySite;
import com.microsoft.playwright.Page;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;

/**
 * Registers a Supplier Request like {@code register-supplier}, but with no selectors for the form: it tells the
 * workspace's model (AI Settings) the goal and gives it {@link PageTools} to look, fill and click. Spring AI runs
 * the loop. Start it from a request's bot tab with Run now.
 *
 * <p>The bot still decides what counts: the reference is read from the page, never from the model's words, and
 * check-supplier confirms it. Tokens count towards the Run as user's and the workspace's AI limits.
 */
@BaobabBot(name = "ai-register-supplier",
        help = "Registers the supplier on the sample registry by letting the workspace's AI work the page, then has check-supplier confirm it.",
        documents = "SupplierRequest")
public class AiRegisterSupplierBot implements Bot {
    private static final int MAX_MOVES = 12;
    private static final String RULES = """
            You operate a web page for a back-office bot. Use look first and after every move.
            Use only ids that look shows. Type secrets exactly as the placeholders you are given.
            Stop when the page shows the goal is reached, or when you can't reach it; then say which in one line.""";

    private final RegistrySite site;
    private final Registrations registrations;

    public AiRegisterSupplierBot(RegistrySite site, Registrations registrations) {
        this.site = site;
        this.registrations = registrations;
    }

    @Override
    public void run(BotRun run) {
        SupplierRequest request = run.document(SupplierRequest.class);
        if (request == null) {
            run.fail("Start it from a Supplier Request.");
            return;
        }
        String supplier = request.getSupplierName();

        // One step: the browser session and the model's moves belong together, so an interrupted attempt starts over.
        String reference = run.step("register with AI", () -> {
            Page page = run.<PlaywrightBrowser.Session>resource(PlaywrightBrowser.NAME).page();
            page.navigate(site.url());
            PageTools tools = new PageTools(page, Map.of("user", site.user(), "password", site.password()), MAX_MOVES,
                    (move, line) -> {
                        run.progress(move, MAX_MOVES);
                        run.attach("move-" + move + ".png", page.screenshot());
                    });
            String answer = Baobab.ai().client().prompt()
                    .system(RULES)
                    .user("Sign in with user {{user}} and password {{password}}. Then register the supplier \"" + supplier
                            + "\" with contact email \"" + request.getContactEmail() + "\". The goal is reached when the page shows a registration reference.")
                    .tools(tools)
                    .call().content();
            run.attach("ai-moves.txt", (String.join("\n", tools.moves()) + "\n\nModel: " + answer).getBytes(StandardCharsets.UTF_8));
            var shown = page.locator("#reg-reference");
            // Not reached: the page may be half done, so a person looks at the moves and screenshots first.
            if (!shown.isVisible()) throw BaobabBotException.needsPerson("The page shows no reference. See ai-moves.txt and the screenshots.");
            return shown.textContent().trim();
        });

        BotRunView check = run.startAndWait("check-supplier", request, Duration.ofMinutes(10),
                Map.of("supplier", supplier, "reference", reference));
        boolean found = check.isDone() && Boolean.TRUE.equals(check.result("found", Boolean.class));
        run.step("save on the request", () -> {
            registrations.save(request.getName(), reference, found,
                    found ? "Registered by AI and confirmed by " + check.id() + "." : "The registry check said " + check.state().label() + ".");
            return true;
        });
        run.result(Map.of("reference", reference, "checked", found));
    }
}
