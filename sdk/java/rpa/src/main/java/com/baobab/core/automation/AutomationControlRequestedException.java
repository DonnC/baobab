package com.baobab.core.automation;

/** Cooperative control is not proof that an in-flight external effect did not happen. */
public final class AutomationControlRequestedException extends AutomationException {
    public AutomationControlRequestedException(String control) { super("CONTROL_REQUESTED", "Execution control requested: " + control, Effect.UNKNOWN); }
}
