package com.baobab.core.automation;

/** Provider-only signal before business execution: one bounded reacquisition is safe. */
public final class AutomationSessionExpiredException extends AutomationException {
    public AutomationSessionExpiredException() { super("SESSION_EXPIRED", "Resource session expired before execution", Effect.NONE); }
}
