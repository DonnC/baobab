package com.baobab.core.siteevent;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Runs a bean method on every server when a site event with this topic arrives. The method takes one
 * {@link SiteEvent}. It runs on its own virtual thread, as the framework in the event's workspace.
 *
 * <pre>{@code
 * @BaobabOnSiteEvent("billing.rates-changed")
 * void ratesChanged(SiteEvent event) {
 *     localRates.remove(event.text("pair"));
 * }
 * }</pre>
 */
@Documented
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.METHOD)
public @interface BaobabOnSiteEvent {

    /** The topic, such as {@code billing.rates-changed}. */
    String value();
}
