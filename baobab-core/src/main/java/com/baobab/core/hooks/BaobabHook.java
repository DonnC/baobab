package com.baobab.core.hooks;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Annotation to mark a Spring bean method as a document lifecycle hook.
 * 
 * <p>
 * Example:
 * 
 * <pre>
 * &#64;Component
 * public class MyHooks {
 *     @BaobabHook(resource = "SalesInvoice", event = HookEvent.BEFORE_SAVE)
 *     public void calculateTotals(BaobabDocument doc, HookContext ctx) { ... }
 * }
 * </pre>
 * </p>
 */
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.METHOD)
public @interface BaobabHook {
    /**
     * The resource name (document type) to hook into, or {@code "*"} for every document type: then the hook must be
     * {@code mode = ASYNC} and {@code AFTER_SAVE} or {@code AFTER_DELETE}. It runs after commit on the bounded hook
     * queue, and what it saves does not call it again; {@code context.documentType()} says which type changed.
     */
    String resource();

    /**
     * The lifecycle event to listen for.
     */
    HookEvent event();

    /**
     * Whether this hook should run inline and block the lifecycle or be dispatched
     * as a fire-and-forget side effect.
     */
    HookExecutionMode mode() default HookExecutionMode.SYNC;

    /**
     * Lower values execute first. Ties preserve registration order.
     */
    int order() default 100;
}
