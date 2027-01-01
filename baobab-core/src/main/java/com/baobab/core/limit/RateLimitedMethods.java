package com.baobab.core.limit;

import com.baobab.core.exception.BaobabLimitReachedException;
import com.baobab.core.security.TenantContext;
import java.lang.reflect.Method;
import java.time.Duration;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import org.jspecify.annotations.Nullable;

/** Applies {@link BaobabRateLimit} to a method before it runs; shared by REST methods and server methods. */
public final class RateLimitedMethods {

    private static final Map<Method, Optional<BaobabRateLimit>> FOUND = new ConcurrentHashMap<>();

    private RateLimitedMethods() {
    }

    /** The method's limit, if it has one. */
    public static @Nullable BaobabRateLimit of(Method method) {
        return FOUND.computeIfAbsent(method, found -> Optional.ofNullable(found.getAnnotation(BaobabRateLimit.class)))
                .orElse(null);
    }

    /**
     * Counts one call of {@code method}, or refuses it with {@link BaobabLimitReachedException}. Null when the method
     * has no limit, or when running as the framework (jobs, hooks and the server itself are never limited).
     */
    public static @Nullable LimitResult check(BaobabLimits limits, Method method, @Nullable String address) {
        BaobabRateLimit limit = of(method);
        if (limit == null) return null;
        var execution = TenantContext.current().orElse(null);
        if (execution != null && execution.systemMode()) return null;
        String name = limit.name().isBlank()
                ? (method.getDeclaringClass().getSimpleName() + "." + method.getName()).replaceAll("[^A-Za-z0-9._-]", "-")
                : limit.name();
        String person = execution == null ? null : execution.userId();
        String subject = switch (limit.by()) {
            case WORKSPACE -> "workspace";
            case ADDRESS -> address != null ? "address/" + address : person != null ? "person/" + person : null;
            case PERSON -> person != null && !person.isBlank() ? "person/" + person : address != null ? "address/" + address : null;
        };
        if (subject == null) subject = "anonymous";
        LimitResult result = limits.rate(name, limit.max(), Duration.ofSeconds(Math.max(1, limit.seconds()))).hit(subject);
        if (!result.allowed()) throw new BaobabLimitReachedException(name, result);
        return result;
    }
}
