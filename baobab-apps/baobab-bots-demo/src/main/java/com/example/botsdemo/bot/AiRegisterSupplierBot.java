package com.example.botsdemo.bot;

import com.baobab.core.bot.BaobabBot;
import com.baobab.core.bot.Bot;
import com.baobab.core.bot.BotRun;
import com.baobab.core.bot.BotRunView;
import com.baobab.core.exception.BaobabBotException;
import com.example.botsdemo.ai.BaobabDecider;
import com.example.botsdemo.ai.PagePilot;
import com.example.botsdemo.ai.PlaywrightScreen;
import com.example.botsdemo.ai.Screen;
import com.example.botsdemo.browser.PlaywrightBrowser;
import com.example.botsdemo.document.SupplierRequest;
import com.example.botsdemo.registry.Registrations;
import com.example.botsdemo.registry.RegistrySite;
import com.microsoft.playwright.Page;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;

/**
 * Registers a Supplier Request like {@code register-supplier}, but without a script of selectors: it gives the
 * workspace's model (AI Settings) the goal and lets it work the registry page one checked move at a time. Start it
 * from a request's bot tab with Run now.
 *
 * <p>What keeps it safe and cheap: the model only sees the page's visible fields, buttons and text (short, and on our
 * own page), never the password, which it types as {@code {{password}}}; each move is checked against the page before
 * it runs; "done" counts only when the page shows a reference; it stops after {@value #MAX_MOVES} moves; and the tokens
 * count towards the Run as user's and the workspace's AI limits. Each move is kept with a screenshot, and the reference
 * is read from the page, never taken from the model's words. check-supplier then confirms it, as for the scripted bot.
 */
@BaobabBot(name = "ai-register-supplier",
        help = "Registers the supplier on the sample registry by letting the workspace's AI work the page, then has check-supplier confirm it.",
        documents = "SupplierRequest")
public class AiRegisterSupplierBot implements Bot {
    static final int MAX_MOVES = 12;
    private static final String REFERENCE = "reg-reference";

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
        String email = request.getContactEmail() == null ? "" : request.getContactEmail();
        String goal = "Sign in with user {{user}} and password {{password}}, then register the supplier \"" + supplier
                + "\" with contact email \"" + email + "\", and stop when the page shows the registration reference.";

        // One step: the browser and the model's moves belong together, so an interrupted attempt is not half replayed.
        String reference = run.step("register with AI", () -> {
            Page page = run.<PlaywrightBrowser.Session>resource(PlaywrightBrowser.NAME).page();
            page.navigate(site.url());
            PagePilot pilot = new PagePilot(new BaobabDecider(), Map.of("user", site.user(), "password", site.password()), MAX_MOVES);
            PagePilot.Outcome outcome = pilot.fly(new PlaywrightScreen(page), goal, AiRegisterSupplierBot::showsReference,
                    (move, line, screen) -> {
                        run.progress(move, MAX_MOVES);
                        run.attach("move-" + move + ".png", screen.screenshot());
                    });
            run.attach("ai-moves.txt", String.join("\n", outcome.moves()).getBytes(StandardCharsets.UTF_8));
            // Not reached: the page may be half done, so a person looks at the moves and screenshots before trying again.
            if (!outcome.reached()) throw BaobabBotException.needsPerson(outcome.reason() + " See ai-moves.txt and the screenshots.");
            return page.textContent("#" + REFERENCE).trim();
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

    /** The goal is reached when the page shows a registration reference. */
    static boolean showsReference(Screen screen) {
        return screen.text().matches("(?s).*Reference: REG-\\d{6}.*");
    }
}
