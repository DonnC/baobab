package com.baobab.server.auth;

import jakarta.servlet.*;
import jakarta.servlet.http.*;
import org.springframework.web.filter.OncePerRequestFilter;
import java.io.IOException;

/** Address protection executes before parsing credential JSON; forwarded headers are not trusted here. */
public final class LoginRateLimitFilter extends OncePerRequestFilter {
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
            response.setStatus(503); response.setContentType("application/json");
            response.getWriter().write("{\"message\":\"Authentication is temporarily unavailable\"}"); return;
        }
        if (!decision.allowed()) {
            response.setStatus(429); response.setHeader("Retry-After", Long.toString(decision.retryAfterSeconds()));
            response.setHeader("Cache-Control", "no-store"); response.setContentType("application/json");
            response.getWriter().write("{\"message\":\"Too many sign-in attempts. Try again later.\"}"); return;
        }
        chain.doFilter(request, response);
    }
}
