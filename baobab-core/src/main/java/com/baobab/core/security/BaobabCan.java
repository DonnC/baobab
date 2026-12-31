package com.baobab.core.security;

import org.springframework.security.access.prepost.PreAuthorize;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Lets a method run only when the caller may do {@code action} on one record, checked as Desk and REST check it: the
 * role, the record scopes, shares and the caller's relations to the record at its current stage.
 *
 * <pre>{@code
 * @BaobabCan(document = "Invoice", action = "approve", record = "#invoiceName")
 * public void approve(String invoiceName) { ... }
 * }</pre>
 *
 * <p>{@code record} is a Spring expression for the record's name or id, usually a parameter. An app can build its own
 * one-word annotations on it:</p>
 *
 * <pre>{@code
 * @Retention(RetentionPolicy.RUNTIME)
 * @BaobabCan(document = "Invoice", action = "approve", record = "#request.invoice")
 * public @interface CanApproveInvoice {}
 * }</pre>
 *
 * <p>A refusal is a 403, the same as {@code @PreAuthorize}. A missing record is refused too, so a caller learns
 * nothing about records out of their reach.</p>
 */
@Target({ElementType.METHOD, ElementType.TYPE, ElementType.ANNOTATION_TYPE})
@Retention(RetentionPolicy.RUNTIME)
@Documented
@PreAuthorize("hasPermission({record}, '{document}', '{action}')")
public @interface BaobabCan {
    /** The document type, such as Invoice. */
    String document();

    /** The action: READ, WRITE, DELETE, or the document's own, such as approve. */
    String action();

    /** A Spring expression for the record's name or id, such as {@code #name} or {@code #request.invoice}. */
    String record();
}
