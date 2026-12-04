package com.baobab.core.automation;

/**
 * A source of start requests from outside Baobab: a message queue, a webhook, a watched folder. Apps implement
 * this as a Spring bean with the client library they choose; the framework ships no broker.
 *
 * <p>Baobab calls {@link #start} once the server is ready and {@link #stop} when it shuts down. For each message,
 * call {@link AutomationSubmitter#submit} and acknowledge the message to its source only after it returns:
 * from then on the request is durably accepted. A redelivered message with the same business key is accepted
 * once, so at-least-once delivery is safe.
 */
public interface AutomationIngressAdapter {
    /** A short name, recorded as the source of every request this adapter submits. */
    String name();

    void start(AutomationSubmitter submitter);

    default void stop() {}
}
