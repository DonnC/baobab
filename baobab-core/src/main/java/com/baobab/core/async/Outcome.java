package com.baobab.core.async;

import com.baobab.core.exception.BaobabAsyncException;
import com.baobab.core.exception.BaobabException;

import java.util.Optional;
import java.util.function.Supplier;

/**
 * How one piece of async work ended: a value, or the reason it has none. Never throws on its own; ask for the value
 * with {@link #get()} (throws the failure), {@link #orElse} or {@link #value()}.
 *
 * <pre>{@code
 * Rate rate = Baobab.async().within(Duration.ofMillis(800)).call(() -> fx.rate("USD", "ZWG")).orElse(lastKnownRate);
 * }</pre>
 */
public final class Outcome<T> {
    private final T value;
    private final BaobabException failure;

    private Outcome(T value, BaobabException failure) {
        this.value = value;
        this.failure = failure;
    }

    public static <T> Outcome<T> ok(T value) {
        return new Outcome<>(value, null);
    }

    public static <T> Outcome<T> failed(BaobabException failure) {
        return new Outcome<>(null, failure);
    }

    public boolean ok() { return failure == null; }

    public boolean failed() { return failure != null; }

    /** True when it was stopped for taking longer than its limit. */
    public boolean timedOut() {
        return failure instanceof BaobabAsyncException async && async.getReason() == BaobabAsyncException.Reason.TIMED_OUT;
    }

    /** The value; throws the failure when there is none. */
    public T get() {
        if (failure != null) throw failure;
        return value;
    }

    public T orElse(T other) {
        return failure == null ? value : other;
    }

    public T orElseGet(Supplier<? extends T> other) {
        return failure == null ? value : other.get();
    }

    /** The value, empty when it failed or the work gave none. */
    public Optional<T> value() {
        return failure == null ? Optional.ofNullable(value) : Optional.empty();
    }

    /** Why it failed: a Baobab exception the work threw, or {@link BaobabAsyncException} with the original as cause. */
    public Optional<BaobabException> failure() {
        return Optional.ofNullable(failure);
    }

    @Override
    public String toString() {
        return failure == null ? "Outcome[ok]" : "Outcome[failed: " + failure.getMessage() + "]";
    }
}
