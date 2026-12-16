package com.baobab.server.auth;

import com.baobab.server.api.BaobabProblem;
import jakarta.servlet.*;
import jakarta.servlet.http.*;
import org.springframework.http.HttpStatus;
import org.springframework.web.filter.OncePerRequestFilter;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;
import java.io.IOException;

/** Address protection executes before parsing credential JSON; forwarded headers are not trusted here. */
public final class LoginRateLimitFilter extends OncePerRequestFilter {
    private static final ObjectMapper MAPPER = JsonMapper.builderWithJackson2Defaults().build();
    private final LoginRateLimiter limits;
    public LoginRateLimitFilter(LoginRateLimiter limits) { this.limits = limits; }
    @Override protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        if (!request.getMethod().equals("POST") || !java.util.Set.of("/api/auth/login", "/api/auth/register", "/api/auth/verification/start", "/api/auth/verification/complete").contains(request.getRequestURI().substring(request.getContextPath().length()))) {
            chain.doFilter(request, response); return;
        }
        LoginRateLimiter.Decision decision;
        try { decision = limits.address(request.getRemoteAddr()); }
        catch (RuntimeException exception) {
            BaobabProblem.write(MAPPER, request, response, HttpStatus.SERVICE_UNAVAILABLE,
                    "Authentication is temporarily unavailable", "ERR-AUTH-003"); return;
        }
        if (!decision.allowed()) {
            response.setHeader("Retry-After", Long.toString(decision.retryAfterSeconds()));
            response.setHeader("Cache-Control", "no-store");
            BaobabProblem.write(MAPPER, request, response, HttpStatus.TOO_MANY_REQUESTS,
                    "Too many sign-in attempts. Try again later.", "ERR-HTTP-429"); return;
        }
        chain.doFilter(request, response);
    }
}
