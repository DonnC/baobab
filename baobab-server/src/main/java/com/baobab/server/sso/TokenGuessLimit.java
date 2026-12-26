package com.baobab.server.sso;

import com.baobab.server.auth.LoginRateLimiter;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;

/**
 * Wrong connected-app secrets on the token endpoint are counted per address, like wrong API secrets, so a secret
 * cannot be guessed without limit. A right secret is not counted.
 */
final class TokenGuessLimit extends OncePerRequestFilter {
    private static final String TENANT = "sso";
    private final LoginRateLimiter limits;

    TokenGuessLimit(LoginRateLimiter limits) {
        this.limits = limits;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return !"POST".equals(request.getMethod()) || !request.getRequestURI().endsWith("/oauth2/token");
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String address = request.getRemoteAddr();
        if (limits.clientBlocked(TENANT, address)) {
            response.setHeader("Retry-After", "60");
            response.setHeader("Cache-Control", "no-store");
            response.setStatus(429);
            response.setContentType("application/json");
            response.getWriter().write("{\"error\":\"slow_down\",\"error_description\":\"Too many wrong client secrets. Wait a minute.\"}");
            return;
        }
        chain.doFilter(request, response);
        if (response.getStatus() == 401) {
            limits.clientFailure(TENANT, address);
        }
    }
}
