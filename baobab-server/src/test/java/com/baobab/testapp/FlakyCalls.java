package com.baobab.testapp;

import org.springframework.resilience.annotation.ConcurrencyLimit;
import org.springframework.resilience.annotation.Retryable;
import org.springframework.stereotype.Component;

import java.util.concurrent.atomic.AtomicInteger;

/** A call that fails twice before it works, as an unsteady vendor does. */
@Component
public class FlakyCalls {
    private final AtomicInteger attempts = new AtomicInteger();

    @Retryable(includes = IllegalStateException.class, maxRetries = 3, delay = 10)
    @ConcurrencyLimit(1)
    public int flaky() {
        int attempt = attempts.incrementAndGet();
        if (attempt % 3 != 0) throw new IllegalStateException("Not yet");
        return attempt;
    }
}
