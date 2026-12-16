package com.baobab.ai;

import com.baobab.core.exception.BaobabAiException;
import org.jspecify.annotations.Nullable;

/** The same words for every provider's failures. */
public final class ProviderFailures {

    private ProviderFailures() {
    }

    /** @param status the HTTP status the provider answered with */
    public static BaobabAiException answered(String provider, int status, @Nullable String detail, Throwable cause) {
        String said = detail == null || detail.isBlank() ? "HTTP " + status : detail;
        return switch (status) {
            case 401, 403 -> new BaobabAiException(BaobabAiException.Reason.PROVIDER_AUTHENTICATION,
                    provider + " rejected the API key: " + said, cause);
            case 429, 503, 529 -> new BaobabAiException(BaobabAiException.Reason.PROVIDER_RATE_LIMITED,
                    provider + " is busy or the rate limit was reached. Try again shortly.", cause);
            default -> new BaobabAiException(BaobabAiException.Reason.PROVIDER_FAILED,
                    provider + " returned an error: " + said, cause);
        };
    }

    public static BaobabAiException unreachable(String provider, Throwable cause) {
        return new BaobabAiException(BaobabAiException.Reason.PROVIDER_FAILED,
                provider + " could not be reached: " + cause.getMessage(), cause);
    }

    /** The first {@code type} among {@code failure} and its causes. */
    public static <T extends Throwable> @Nullable T find(Throwable failure, Class<T> type) {
        for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
            if (type.isInstance(cause)) return type.cast(cause);
        }
        return null;
    }
}
