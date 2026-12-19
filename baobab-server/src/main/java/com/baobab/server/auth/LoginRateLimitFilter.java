package com.baobab.server.auth;

import com.baobab.core.exception.BaobabErrors;
import com.baobab.server.api.BaobabProblem;
import jakarta.servlet.*;
import jakarta.servlet.http.*;
import org.springframework.http.HttpStatus;
import org.springframework.security.web.util.matcher.RequestMatcher;
import org.springframework.web.filter.OncePerRequestFilter;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;
import java.io.IOException;

/** Address protection executes before parsing credential JSON; forwarded headers are not trusted here. */
public final class LoginRateLimitFilter extends OncePerRequestFilter {
    private static final ObjectMapper MAPPER = JsonMapper.builderWithJackson2Defaults().build();
    private final LoginRateLimiter limits;
    private final RequestMatcher signInRequests;
    public LoginRateLimitFilter(LoginRateLimiter limits, RequestMatcher signInRequests) { this.limits = limits; this.signInRequests = signInRequests; }
    @Override protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        if (!request.getMethod().equals("POST") || !signInRequests.matches(request)) {
            chain.doFilter(request, response); return;
        }
        LoginRateLimiter.Decision decision;
        try { decision = limits.address(request.getRemoteAddr()); }
        catch (RuntimeException exception) {
            BaobabProblem.write(MAPPER, request, response, HttpStatus.SERVICE_UNAVAILABLE,
                    "Authentication is temporarily unavailable", BaobabErrors.SIGN_IN_DOWN); return;
        }
        if (!decision.allowed()) {
            response.setHeader("Retry-After", Long.toString(decision.retryAfterSeconds()));
            response.setHeader("Cache-Control", "no-store");
            BaobabProblem.write(MAPPER, request, response, HttpStatus.TOO_MANY_REQUESTS,
                    "Too many sign-in attempts. Try again later.", BaobabErrors.TOO_MANY); return;
        }
        chain.doFilter(request, response);
    }
}
