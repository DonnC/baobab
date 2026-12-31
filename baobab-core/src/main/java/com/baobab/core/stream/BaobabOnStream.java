package com.baobab.core.stream;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Handles each event of a stream once for the group, on whichever server takes it. The method takes one
 * {@link StreamEvent} and runs as the framework in the event's workspace. If it throws, the event is tried again a
 * minute later, on any server; after five tries it moves to the stream {@code <name>.dead}.
 *
 * <pre>{@code
 * @BaobabOnStream(stream = "billing.payments", group = "ledger")
 * void post(StreamEvent payment) {
 *     ledger.post(payment.text("account"), payment.number("cents"));
 * }
 * }</pre>
 */
@Documented
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.METHOD)
public @interface BaobabOnStream {
    /** The stream, such as {@code billing.payments}. */
    String stream();

    /** Who handles it: each group gets every event once, shared among its servers. Such as {@code ledger}. */
    String group();
}
