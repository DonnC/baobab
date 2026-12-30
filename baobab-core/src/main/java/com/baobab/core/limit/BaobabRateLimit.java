package com.baobab.core.limit;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Limits how often a REST method or a {@code @BaobabMethod} runs, counted on every server of the site. Once used up
 * the caller gets HTTP 429 (BB-19) with {@code Retry-After}; every answer carries {@code RateLimit-Limit},
 * {@code RateLimit-Remaining} and {@code RateLimit-Reset}.
 *
 * <pre>{@code
 * @BaobabRateLimit(max = 10, seconds = 60)                 // ten a minute for each person
 * @BaobabMethod(permission = "submit")
 * public Map<String, Object> requestQuote(Loan loan, Map<String, Object> args) { ... }
 *
 * @BaobabRateLimit(max = 1000, seconds = 3600, by = BaobabRateLimit.By.WORKSPACE)
 * @PostMapping("/api/billing/sync")
 * public SyncResult sync() { ... }
 * }</pre>
 */
@Documented
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.METHOD)
public @interface BaobabRateLimit {

    /** The most calls in any window of {@link #seconds()}. */
    long max();

    /** The window, in seconds. */
    long seconds() default 60;

    /** What is counted. */
    By by() default By.PERSON;

    /** The limit's name, shared by methods that should count together; the class and method name when empty. */
    String name() default "";

    enum By {
        /** Each signed-in person (or API key, which acts as its user); the address when nobody is signed in. */
        PERSON,
        /** The whole workspace together. */
        WORKSPACE,
        /** Each client address (REST methods only; server methods count per person). */
        ADDRESS
    }
}
