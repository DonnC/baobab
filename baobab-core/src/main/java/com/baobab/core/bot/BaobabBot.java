package com.baobab.core.bot;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import org.springframework.stereotype.Component;

/**
 * Marks a class as a bot. It is a Spring bean that implements {@link Bot}; at start-up Baobab creates or updates its
 * Bot record, where administrators turn it on, pick the user it acts as and how many runs go at once.
 *
 * <pre>
 * {@literal @}BaobabBot(name = "supplier-onboarding", documents = "Supplier", uses = "supplier-portal")
 * public class SupplierOnboarding implements Bot {
 *     public void run(BotRun run) {
 *         Supplier supplier = run.document(Supplier.class);
 *         String portalId = run.step("register", () -> portal.register(supplier));
 *         run.result(Map.of("portalId", portalId));
 *     }
 * }
 * </pre>
 */
@Documented
@Component
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
public @interface BaobabBot {

    /** Unique across the site, lower case with dashes ({@code account-creation}). Other apps start the bot by this name. */
    String name();

    /** Shown in Desk; defaults to the name in words. */
    String label() default "";

    /** What the bot does, shown on its Bot record. */
    String help() default "";

    /** Document types it works on: their records get a bot tab with its runs and a Start button. */
    String[] documents() default {};

    /** Names of the systems or resources it needs ({@code core-banking}): for holds and {@link BotResource}s. */
    String[] uses() default {};
}
