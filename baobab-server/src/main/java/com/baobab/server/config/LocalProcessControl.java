package com.baobab.server.config;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.SpringApplication;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;
import sun.misc.Signal;
import sun.misc.SignalHandler;

/**
 * How {@code baobab up} keeps a local server running and stops it cleanly on every system. Both settings are passed by
 * the CLI, and do nothing otherwise.
 *
 * <ul>
 *   <li>{@code baobab.local.ignore-interrupt}: Ctrl+C in the terminal that ran {@code baobab up} does not stop the
 *   server. On macOS and Linux the CLI does this with the shell; on Windows, where Ctrl+C reaches every program in the
 *   terminal, the server ignores it itself.</li>
 *   <li>{@code baobab.local.stop-file}: {@code baobab down} creates this file to ask for a clean stop (Windows has no
 *   polite stop signal); the server sees it within a second, removes it and shuts down as it would on SIGTERM.</li>
 * </ul>
 */
@Component
class LocalProcessControl implements ApplicationRunner {
    private static final Logger log = LoggerFactory.getLogger(LocalProcessControl.class);
    private static final Duration LOOK_EVERY = Duration.ofSeconds(1);

    private final Environment environment;
    private final ConfigurableApplicationContext context;

    LocalProcessControl(Environment environment, ConfigurableApplicationContext context) {
        this.environment = environment;
        this.context = context;
    }

    @Override
    public void run(ApplicationArguments args) {
        if (environment.getProperty("baobab.local.ignore-interrupt", Boolean.class, false)) {
            Signal.handle(new Signal("INT"), SignalHandler.SIG_IGN);
        }
        String stopFile = environment.getProperty("baobab.local.stop-file");
        if (stopFile == null || stopFile.isBlank()) return;
        Path request = Path.of(stopFile);
        Thread.ofVirtual().name("baobab-stop-request").start(() -> watch(request));
    }

    private void watch(Path request) {
        try {
            Files.deleteIfExists(request);   // an old request from a server that died before it saw it
            while (context.isActive()) {
                if (Files.exists(request)) {
                    Files.deleteIfExists(request);
                    log.info("Stopping: baobab down asked for it.");
                    System.exit(SpringApplication.exit(context));
                }
                Thread.sleep(LOOK_EVERY);
            }
        } catch (InterruptedException stopped) {
            Thread.currentThread().interrupt();
        } catch (Exception unexpected) {
            log.warn("The stop request file {} could not be watched: {}", request, unexpected.getMessage());
        }
    }
}
