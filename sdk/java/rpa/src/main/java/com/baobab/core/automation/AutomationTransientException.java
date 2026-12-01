package com.baobab.core.automation;

/** A known no-effect temporary failure; the manager still enforces the configured retry budget. */
public final class AutomationTransientException extends AutomationException {
    public AutomationTransientException(String message) { super("TRANSIENT", message, Effect.NONE); }
}
