package com.example.botsdemo.bot;

import com.baobab.core.bot.BaobabBot;
import com.baobab.core.bot.Bot;
import com.baobab.core.bot.BotRun;
import com.example.botsdemo.browser.SeleniumBrowser;
import com.example.botsdemo.document.SupplierRequest;
import com.example.botsdemo.registry.RegistrySite;
import java.util.Map;
import org.openqa.selenium.By;
import org.openqa.selenium.WebDriver;

/**
 * Looks a registration up on the sample registry with Selenium. Started about a Supplier Request it checks that
 * request's supplier and reference; otherwise its input says what ({@code supplier} and {@code reference}), so any bot,
 * person or system can start it. A lookup changes nothing, so it is safe to repeat.
 */
@BaobabBot(name = "check-supplier",
        help = "Looks up a supplier and reference on the sample registry and answers found or not.",
        documents = "SupplierRequest")
public class CheckSupplierBot implements Bot {
    private final RegistrySite site;

    public CheckSupplierBot(RegistrySite site) {
        this.site = site;
    }

    @Override
    public void run(BotRun run) {
        // Started from a Supplier Request (Run now on its bot tab), it checks that request; otherwise the input says what.
        SupplierRequest request = run.document(SupplierRequest.class);
        String supplier = request != null ? request.getSupplierName() : run.input("supplier", String.class);
        String given = run.input("reference", String.class);
        String reference = given == null && request != null ? request.getRegistryReference() : given;
        if (supplier == null || reference == null) {
            run.fail(request != null ? "This request has no registry reference yet. Register it first."
                    : "Give supplier and reference in the input.");
            return;
        }
        // A lookup can be repeated, so the step checks by running again.
        Boolean found = run.step("look up", 3, null, () -> {
            WebDriver browser = run.resource(SeleniumBrowser.NAME);
            browser.get(site.url());
            browser.findElement(By.id("reg-lookup-name")).sendKeys(supplier);
            browser.findElement(By.id("reg-lookup-reference")).sendKeys(reference);
            browser.findElement(By.id("reg-lookup-button")).click();
            return "Found".equals(browser.findElement(By.id("reg-lookup-result")).getText().trim());
        });
        run.result(Map.of("found", Boolean.TRUE.equals(found)));
    }
}
