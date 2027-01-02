package com.example.botsdemo.bot;

import com.baobab.core.bot.BaobabBot;
import com.baobab.core.bot.Bot;
import com.baobab.core.bot.BotRun;
import com.baobab.core.exception.BaobabBotException;
import com.example.botsdemo.ai.PageTools;
import com.example.botsdemo.browser.PlaywrightBrowser;
import com.example.botsdemo.document.SupplierRequest;
import com.example.botsdemo.registry.Registrations;
import com.example.botsdemo.registry.RegistrySite;
import com.microsoft.playwright.Page;
import java.util.Map;

/**
 * Registers a Supplier Request by telling the workspace's AI the goal: no selectors, no steps. {@link PageTools} lets
 * the AI look, fill and click safely. The bot reads the reference from the page, never from the AI's words.
 */
@BaobabBot(name = "ai-register-supplier",
        help = "Registers the supplier on the sample registry by telling the workspace's AI what to do.",
        documents = "SupplierRequest")
public class AiRegisterSupplierBot implements Bot {
    private final RegistrySite site;
    private final Registrations registrations;

    public AiRegisterSupplierBot(RegistrySite site, Registrations registrations) {
        this.site = site;
        this.registrations = registrations;
    }

    @Override
    public void run(BotRun run) {
        SupplierRequest request = run.document(SupplierRequest.class);
        String reference = run.step("register with AI", () -> {
            Page page = run.<PlaywrightBrowser.Session>resource(PlaywrightBrowser.NAME).page();
            page.navigate(site.url());
            PageTools.work(run, page, "Sign in with {{user}} and {{password}}. Register the supplier \"" + request.getSupplierName()
                    + "\" with the email " + request.getContactEmail() + ". Stop when the page shows a registration reference.", site.secrets());
            if (!page.isVisible("#reg-reference")) throw BaobabBotException.needsPerson("No reference on the page; see the screenshots.");
            return page.textContent("#reg-reference").trim();
        });
        registrations.save(request.getName(), reference, true, "Registered by AI.");
        run.result(Map.of("reference", reference));
    }
}
