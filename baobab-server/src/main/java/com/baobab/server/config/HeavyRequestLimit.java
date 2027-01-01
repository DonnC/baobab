package com.baobab.server.config;

import com.baobab.core.exception.BaobabErrors;
import com.baobab.core.limit.BaobabLimit;
import com.baobab.core.limit.BaobabLimits;
import com.baobab.core.limit.LimitResult;
import com.baobab.core.limit.RateLimitedMethods;
import com.baobab.core.exception.BaobabLimitReachedException;
import com.baobab.core.security.TenantContext;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.time.Duration;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.util.AntPathMatcher;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/**
 * Rate limits on REST requests, counted on every server of the site ({@code Baobab.limits()}, Redis).
 *
 * <p>Requests that cost the server far more than a normal read (assistant answers, MCP calls, import uploads, checks
 * and starts, report runs and queries) are limited per signed-in person to
 * {@code baobab.security.heavy-requests-per-minute} together, in any minute. A REST method with
 * {@code @BaobabRateLimit} gets its own limit. Either way the answer carries {@code RateLimit-Limit},
 * {@code RateLimit-Remaining} and {@code RateLimit-Reset}, and a refusal is 429 (BB-19) with {@code Retry-After}.
 * Ordinary reads and saves are not counted; limit those per address at the HTTPS proxy.
 */
@Component
class HeavyRequestLimit implements HandlerInterceptor, WebMvcConfigurer {
    static final String HEAVY = "baobab.heavy-requests";
    private static final String[] HEAVY_PATHS = {"/api/ai/chat", "/api/ai/check", "/api/ai/conversations/*/approvals", "/mcp", "/mcp/**",
            "/api/imports", "/api/imports/*/check", "/api/imports/*/start", "/api/imports/*/resume",
            "/api/reports/*/rows", "/api/reports/*/export", "/api/reports/preview", "/api/reports/list/*/export", "/api/query/*"};

    private final BaobabLimits limits;
    private final BaobabLimit heavy;
    private final AntPathMatcher paths = new AntPathMatcher();

    HeavyRequestLimit(BaobabLimits limits, @Value("${baobab.security.heavy-requests-per-minute:30}") int perMinute) {
        this.limits = limits;
        this.heavy = limits.rate(HEAVY, Math.max(1, perMinute), Duration.ofMinutes(1));
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(this);
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) throws IOException {
        if (handler instanceof HandlerMethod method && RateLimitedMethods.of(method.getMethod()) != null) {
            try {
                headers(response, RateLimitedMethods.check(limits, method.getMethod(), request.getRemoteAddr()));
            } catch (BaobabLimitReachedException refused) {
                headers(response, refused.result());
                throw refused;
            }
        }
        if (!"POST".equals(request.getMethod()) || !heavyPath(request)) return true;
        var execution = TenantContext.current().orElse(null);
        if (execution == null || execution.systemMode()) return true;
        LimitResult result = heavy.hit(execution.userId());
        headers(response, result);
        if (result.allowed()) return true;
        // Written here, not thrown: some heavy endpoints are not controller methods the exception handler covers.
        response.setHeader("Retry-After", Long.toString(result.retryAfterSeconds()));
        response.setStatus(429);
        response.setContentType("application/problem+json");
        response.getWriter().write("{\"title\":\"Too Many Requests\",\"status\":429,\"code\":\""
                + BaobabErrors.LIMIT_REACHED.code() + "\",\"detail\":\"Too many heavy requests in a minute. Wait "
                + result.retryAfterSeconds() + " seconds and try again.\"}");
        return false;
    }

    private boolean heavyPath(HttpServletRequest request) {
        String path = request.getRequestURI().substring(request.getContextPath().length());
        for (String pattern : HEAVY_PATHS) if (paths.match(pattern, path)) return true;
        return false;
    }

    static void headers(HttpServletResponse response, LimitResult result) {
        if (result == null || response.isCommitted()) return;
        response.setHeader("RateLimit-Limit", Long.toString(result.limit()));
        response.setHeader("RateLimit-Remaining", Long.toString(result.remaining()));
        response.setHeader("RateLimit-Reset", Long.toString(Math.max(1, (result.resetAfter().toMillis() + 999) / 1000)));
    }
}
