package com.example.botsdemo;

import com.baobab.core.bot.BaobabBot;
import com.baobab.core.bot.Bot;
import com.baobab.core.bot.BotRun;
import com.baobab.core.bot.BotRunView;
import com.baobab.core.document.BaobabDocument;
import com.baobab.core.service.GenericDocumentService;
import com.microsoft.playwright.Page;
import java.time.Duration;
import java.util.Map;

/**
 * Registers a Supplier Request on the sample registry with Playwright, keeps a screenshot, then starts
 * {@code check-supplier} (a Selenium bot another developer could have written) and waits for its answer.
 *
 * <p>Each {@code run.step} is saved as it finishes. If the server stops mid-run, the run carries on from the first
 * unfinished step. "register" has no check, because the registry can't tell us whether a half-done registration went
 * through: if it is interrupted, the run goes to Needs checking and a person decides.
 */
@BaobabBot(name = "register-supplier", label = "Register supplier",
        help = "Registers the supplier on the sample registry, keeps the reference and has check-supplier confirm it.",
        documents = "SupplierRequest", uses = {"supplier-registry", PlaywrightBrowser.NAME})
public class RegisterSupplierBot implements Bot {
    private final RegistrySite site;
    private final GenericDocumentService documents;

    public RegisterSupplierBot(RegistrySite site, GenericDocumentService documents) {
        this.site = site;
        this.documents = documents;
    }

    @Override
    public void run(BotRun run) {
        BaobabDocument request = run.document(BaobabDocument.class);
        if (request == null) {
            run.fail("Start this bot about a Supplier Request.");
            return;
        }
        String supplier = String.valueOf(request.getData().get("supplier_name"));
        String email = String.valueOf(request.getData().getOrDefault("contact_email", ""));

        String reference = run.step("register", () -> {
            Page page = run.<PlaywrightBrowser.Session>resource(PlaywrightBrowser.NAME).page();
            page.navigate(site.url());
            page.fill("#reg-user", site.user());
            page.fill("#reg-password", site.password());
            page.click("#reg-signin-button");
            page.fill("#reg-name", supplier);
            page.fill("#reg-email", email);
            page.click("#reg-register-button");
            String found = page.textContent("#reg-reference").trim();
            run.attach("registered-" + request.getName() + ".png", page.screenshot());
            return found;
        });

        // Another bot, by name. The wait is on this run's own child, so it can only get this supplier's answer.
        BotRunView check = run.startAndWait("check-supplier", request, Duration.ofMinutes(10),
                Map.of("supplier", supplier, "reference", reference));
        boolean found = check.isDone() && Boolean.TRUE.equals(check.result("found", Boolean.class));

        run.step("save on the request", () -> {
            BaobabDocument stored = documents.getDocument("SupplierRequest", request.getName()).orElseThrow();
            documents.save(documents.applyInput("SupplierRequest", stored, Map.of(
                    "registry_reference", reference,
                    "checked", found,
                    "status", found ? "Registered" : "Problem",
                    "bot_note", found ? "Registered and confirmed by " + check.id() + "." : "The registry check said " + check.state().label() + ".")));
            return true;
        });
        run.result(Map.of("reference", reference, "checked", found));
    }
}
