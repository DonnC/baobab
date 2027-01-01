package com.baobab.core.exception;

import com.baobab.core.limit.LimitResult;
import java.time.Duration;

/** A limit was used up: HTTP 429 with {@code Retry-After} and the {@code RateLimit} headers, code BB-19. */
public class BaobabLimitReachedException extends BaobabCodedException {

    private final String limit;
    private final transient LimitResult result;

    public BaobabLimitReachedException(String limit, LimitResult result) {
        super(BaobabErrors.LIMIT_REACHED, "Too many requests. Wait " + result.retryAfterSeconds() + " seconds and try again.", null);
        this.limit = limit;
        this.result = result;
    }

    public String limit() {
        return limit;
    }

    public LimitResult result() {
        return result;
    }

    public Duration retryAfter() {
        return result.retryAfter();
    }
}
