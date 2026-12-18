package com.baobab.core.exception;

import java.lang.reflect.InvocationTargetException;
import java.util.Optional;

public class BaobabHookInvocationException extends BaobabException {

    public BaobabHookInvocationException(String message, Throwable cause) {
        super(message, cause);
    }

    /**
     * The refusal behind a failed hook, such as a validation message or an app's own error code. It is meant for the
     * person whose save it stopped, so it reaches them as it was thrown; any other failure is a server error.
     */
    public static Optional<BaobabException> refusal(Throwable failure) {
        Throwable cause = failure;
        while (cause instanceof BaobabHookInvocationException || cause instanceof InvocationTargetException) {
            cause = cause.getCause();
        }
        return cause instanceof BaobabException refusal && refusal.getStatusCode() < 500 ? Optional.of(refusal) : Optional.empty();
    }

    @Override
    public int getStatusCode() {
        return 500;
    }

    @Override
    public String getStatusReason() {
        return "Internal Server Error";
    }

    @Override
    public ErrorCode code() {
        return BaobabErrors.APP_STEP;
    }
}
