package com.baobab.core.automation;

/** Provider-only signal before business execution: one bounded reacquisition is safe. */
public final class AutomationSessionExpiredException extends RuntimeException {
    public AutomationSessionExpiredException() { super("Resource session expired before execution"); }
}
