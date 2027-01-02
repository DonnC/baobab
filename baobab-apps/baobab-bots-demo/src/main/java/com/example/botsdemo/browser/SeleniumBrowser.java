package com.example.botsdemo.browser;

import com.baobab.core.bot.BotResource;
import com.baobab.core.bot.BotRun;
import java.time.Duration;
import org.openqa.selenium.WebDriver;
import org.openqa.selenium.chrome.ChromeDriver;
import org.openqa.selenium.chrome.ChromeOptions;
import org.openqa.selenium.edge.EdgeDriver;
import org.openqa.selenium.edge.EdgeOptions;
import org.openqa.selenium.firefox.FirefoxDriver;
import org.openqa.selenium.firefox.FirefoxOptions;
import org.openqa.selenium.safari.SafariDriver;
import org.springframework.stereotype.Component;

/** A Selenium browser for one run. Selenium Manager finds or fetches the driver for the installed browser. */
@Component
public class SeleniumBrowser implements BotResource<WebDriver> {
    public static final String NAME = "selenium";

    @Override
    public String name() {
        return NAME;
    }

    @Override
    public WebDriver open(BotRun run) {
        String browser = run.settings().browser() == null ? "" : run.settings().browser();
        boolean headless = run.settings().headless();
        WebDriver driver = switch (browser) {
            case "Firefox" -> new FirefoxDriver(headless ? new FirefoxOptions().addArguments("-headless") : new FirefoxOptions());
            case "Edge" -> new EdgeDriver(headless ? new EdgeOptions().addArguments("--headless=new") : new EdgeOptions());
            case "Safari / WebKit" -> new SafariDriver();
            default -> new ChromeDriver(headless ? new ChromeOptions().addArguments("--headless=new") : new ChromeOptions());
        };
        driver.manage().timeouts().implicitlyWait(Duration.ofSeconds(10));
        return driver;
    }

    @Override
    public void close(WebDriver driver) {
        driver.quit();
    }
}
