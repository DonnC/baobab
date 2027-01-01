package com.example.botsdemo;

import com.baobab.core.bot.BaobabBot;
import com.baobab.core.bot.Bot;
import com.baobab.core.bot.BotRun;
import java.util.Map;
import org.openqa.selenium.By;
import org.openqa.selenium.WebDriver;

/**
 * Looks a registration up on the sample registry with Selenium. It needs only its input ({@code supplier} and
 * {@code reference}), so any bot, person or system can start it. A lookup changes nothing, so it is safe to repeat.
 */
@BaobabBot(name = "check-supplier", label = "Check supplier",
        help = "Looks up a supplier and reference on the sample registry and answers found or not.",
        documents = "SupplierRequest", uses = {"supplier-registry", SeleniumBrowser.NAME})
public class CheckSupplierBot implements Bot {
    private final RegistrySite site;

    public CheckSupplierBot(RegistrySite site) {
        this.site = site;
    }

    @Override
    public void run(BotRun run) {
        String supplier = run.input("supplier", String.class);
        String reference = run.input("reference", String.class);
        if (supplier == null || reference == null) {
            run.fail("Give supplier and reference in the input.");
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
