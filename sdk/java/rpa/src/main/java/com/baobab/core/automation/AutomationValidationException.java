package com.baobab.core.automation;

/** Validation before a business effect. Do not use this after an uncertain write. */
public final class AutomationValidationException extends AutomationException {
    public AutomationValidationException(String code, String message) { super(code, message, Effect.NONE); }
}
