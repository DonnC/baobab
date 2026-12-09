package com.baobab.core.controller;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Lets a document service method be called from outside:
 * {@code POST /api/document/{documentType}/{name}/method/{methodName}}.
 *
 * <p>{@link #permission()} names what the caller must hold on the document. The default, {@code write}, suits
 * actions that only change the record. Give a decision its own action ({@code approve}, {@code reject},
 * {@code dispatch}) so administrators grant it to roles in Desk, instead of code checking role names:
 *
 * <pre>{@code
 * @BaobabMethod(permission = "approve")
 * public Map<String, Object> approve(PurchaseOrder doc, Map<String, Object> args) { ... }
 * }</pre>
 *
 * <p>The caller also needs read access, and the record must be in their scope. Calls made from code are not
 * checked; use {@code Baobab.requirePermission} there when it matters.
 */
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.METHOD)
public @interface BaobabMethod {

    /** The permission needed: {@code write} (default), another standard one, or the document's own action. */
    String permission() default "write";

    /**
     * Whether the Desk assistant may offer to run this method (always with the user's approval). Off by default:
     * only mark methods that change this record and nothing outside Baobab. Never mark a method that calls a vendor,
     * a payment system or another external service.
     */
    boolean assistant() default false;
}
