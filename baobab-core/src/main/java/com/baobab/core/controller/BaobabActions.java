package com.baobab.core.controller;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Declares a document's actions that code checks itself with {@code Baobab.can}, rather than through a
 * {@link BaobabMethod}: a save rule, a record scope or a hook. Put it on the document's service, or on any bean that
 * names the {@link #document()}, for a document without a service of its own. Declared actions appear in Desk's role grid and may be granted in an app's role files.
 *
 * <pre>{@code
 * @Service
 * @BaobabActions("void_head_office")
 * public class StockVoidService extends DocumentService<StockVoid> {
 *     protected void validate(StockVoid stockVoid) {
 *         if (stockVoid.isHeadOffice() && !Baobab.can("StockVoid", "void_head_office")) { ... }
 *     }
 * }
 * }</pre>
 */
@Documented
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
public @interface BaobabActions {

    /** Lowercase action names. */
    String[] value();

    /** The document type, when the annotation is not on that document's service. */
    String document() default "";
}
