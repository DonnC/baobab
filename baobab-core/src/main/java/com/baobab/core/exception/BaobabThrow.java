package com.baobab.core.exception;

/**
 * Small convenience helpers for throwing Baobab-native runtime exceptions.
 *
 * <p>Java keeps explicit `throw new ...` available, but these helpers give the
 * framework a concise, recognizable way to signal common platform errors in a
 * style that reads consistently across hooks, services, and generated code.</p>
 */
public final class BaobabThrow {

    private BaobabThrow() {
    }

    public static void validation(String message) {
        throw new BaobabValidationException(message);
    }
}
