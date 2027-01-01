package com.baobab.core.automation;

import java.util.Locale;

/** Expected, classified automation failure. Effect certainty must be explicit, never guessed. */
public class AutomationException extends RuntimeException {
    public enum Effect { NONE, UNKNOWN }
    private final String code;
    private final Effect effect;
    public AutomationException(String code, String message, Effect effect) { this(code, message, effect, null); }
    public AutomationException(String code, String message, Effect effect, Throwable cause) {
        super(message, cause);
        if (code == null || code.isBlank() || effect == null) throw new IllegalArgumentException("Code and effect required");
        this.code = code; this.effect = effect;
    }
    public String code() { return code; }
    public Effect effect() { return effect; }
    public StepResult result() { return StepResult.failed(code, effect.name().toLowerCase(Locale.ROOT)); }
}
