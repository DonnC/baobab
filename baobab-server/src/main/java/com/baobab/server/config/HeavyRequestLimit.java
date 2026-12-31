package com.baobab.server.config;

import com.baobab.core.security.TenantContext;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

import java.time.Clock;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Limits each signed-in person on requests that cost the server far more than a normal read: assistant answers,
 * MCP calls and import uploads, checks and starts. Counted per workspace and person in one-minute windows, on each
 * server, so one user or integration cannot tie up the rest. Ordinary reads and saves are not counted; limit those
 * per address at the HTTPS proxy.
 */
@Component
class HeavyRequestLimit implements HandlerInterceptor, WebMvcConfigurer {
    private static final int MAX_PEOPLE = 50_000;
    private final int perMinute;
    private final Clock clock = Clock.systemUTC();
    private final Map<String, long[]> windows = new LinkedHashMap<>(16, 0.75f, true) {
        @Override protected boolean removeEldestEntry(Map.Entry<String, long[]> eldest) { return size() > MAX_PEOPLE; }
    };

    HeavyRequestLimit(@Value("${baobab.security.heavy-requests-per-minute:30}") int perMinute) {
        this.perMinute = Math.max(1, perMinute);
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(this).addPathPatterns("/api/ai/chat", "/api/ai/check", "/api/ai/conversations/*/approvals", "/mcp", "/mcp/**",
                "/api/imports", "/api/imports/*/check", "/api/imports/*/start", "/api/imports/*/resume",
                "/api/reports/*/rows", "/api/reports/*/export", "/api/reports/preview", "/api/reports/list/*/export", "/api/query/*");
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) throws Exception {
        if (!"POST".equals(request.getMethod())) return true;
        var execution = TenantContext.current().orElse(null);
        if (execution == null || execution.systemMode()) return true;
        long retry = consume(execution.tenantId() + "/" + execution.userId());
        if (retry == 0) return true;
        response.setHeader("Retry-After", Long.toString(retry));
        response.setStatus(429);
        response.setContentType("application/json");
        response.getWriter().write("{\"title\":\"Too many requests\",\"status\":429,\"detail\":\"Too many heavy requests in a minute. "
                + "Wait " + retry + " seconds and try again.\"}");
        return false;
    }

    /** 0 when allowed, otherwise the seconds until the window ends. */
    synchronized long consume(String who) {
        long now = clock.millis();
        long[] window = windows.get(who);
        if (window == null || window[0] <= now) {
            windows.put(who, new long[] {now + 60_000, 1});
            return 0;
        }
        if (window[1] >= perMinute) return Math.max(1, (window[0] - now + 999) / 1000);
        window[1]++;
        return 0;
    }
}
