package com.baobab.server.api;

import com.baobab.core.security.*;
import com.baobab.core.utils.BaobabConstants;
import com.baobab.server.auth.BaobabSessionCookie;
import com.baobab.server.auth.BaobabSessionStore;
import com.baobab.server.auth.BaobabAuthenticationGateway;
import com.baobab.server.auth.LoginRateLimiter;
import com.fasterxml.jackson.annotation.JsonAlias;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.authentication.AuthenticationServiceException;
import org.springframework.web.bind.annotation.*;
import java.util.Map;

@RestController
@RequestMapping("/api/auth")
public class BaobabAuthenticationController {
    private final BaobabAuthenticationGateway provider;
    private final BaobabSessionStore sessions;
    private final LoginRateLimiter limits;
    public BaobabAuthenticationController(BaobabAuthenticationGateway provider, BaobabSessionStore sessions, LoginRateLimiter limits) {
        this.provider = provider; this.sessions = sessions;
        this.limits = limits;
    }
    @PostMapping("/login")
    public ResponseEntity<?> login(@RequestBody LoginRequest request, HttpServletRequest servletRequest,
            @RequestHeader(value = BaobabConstants.HEADER_TENANT, defaultValue = BaobabConstants.DEFAULT_TENANT) String tenant) {
        if (request.username() == null || request.username().isBlank() || request.username().length() > 254
                || request.password() == null || request.password().isEmpty() || request.password().length() > 1024
                || tenant.isBlank() || tenant.length() > 100) {
            return ResponseEntity.badRequest().body(Map.of("message", "Username/email, password and tenant are required"));
        }
        try {
            var decision = limits.account(tenant, request.username());
            if (!decision.allowed()) return ResponseEntity.status(429).header("Cache-Control", "no-store")
                    .header("Retry-After", Long.toString(decision.retryAfterSeconds()))
                    .body(Map.of("message", "Too many sign-in attempts. Try again later."));
            BaobabAuthenticatedUser user = provider.authenticate(new BaobabAuthenticationRequest(tenant,
                    request.username().trim(), request.password()));
            if (user == null || !tenant.equals(user.tenantId())) return denied();
            BaobabSessionStore.LoginSession session = sessions.issue(user);
            return ResponseEntity.ok().header("Cache-Control", "no-store")
                    .header(HttpHeaders.SET_COOKIE, BaobabSessionCookie.issue(servletRequest, session.accessToken(), sessions.maxLifetime()))
                    .body(session);
        } catch (AuthenticationServiceException exception) {
            return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).body(Map.of("message", "Authentication is temporarily unavailable"));
        } catch (AuthenticationException exception) { return denied(); }
        catch (RuntimeException exception) {
            // Do not log upstream errors: their messages can contain credentials or response bodies.
            return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).body(Map.of("message", "Authentication is temporarily unavailable"));
        }
    }
    @GetMapping("/me")
    public ResponseEntity<?> me(Authentication authentication) {
        if (authentication == null || !(authentication.getPrincipal() instanceof BaobabAuthenticatedUser user)) return denied();
        return ResponseEntity.ok().header("Cache-Control", "no-store").body(user);
    }
    @PostMapping("/logout")
    public ResponseEntity<?> logout(Authentication authentication, HttpServletRequest servletRequest,
            @RequestHeader(value = "Authorization", defaultValue = "") String authorization) {
        if (authentication == null || !(authentication.getPrincipal() instanceof BaobabAuthenticatedUser)) return denied();
        String token = authorization.startsWith("Bearer ") ? authorization.substring("Bearer ".length())
                : BaobabSessionCookie.read(servletRequest).orElse(null);
        if (token == null) return denied();
        try { sessions.revoke(token); }
        catch (RuntimeException exception) {
            return ResponseEntity.status(503).body(Map.of("message", "Authentication is temporarily unavailable"));
        }
        return ResponseEntity.noContent().header(HttpHeaders.SET_COOKIE, BaobabSessionCookie.clear(servletRequest)).build();
    }
    private ResponseEntity<?> denied() {
        return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body(Map.of("message", "Invalid credentials or identity"));
    }
    public record LoginRequest(@JsonAlias("email") String username, String password) {
        @Override public String toString() { return "LoginRequest[credentials=[REDACTED]]"; }
    }
}
