package com.baobab.server.api;

import com.baobab.core.security.*;
import com.baobab.core.audit.*;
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
    private final org.springframework.beans.factory.ObjectProvider<BaobabCredentialManager> credentials;
    private final BaobabSecurityService security;
    private final AuthorizedDocumentWriter writer;
    public BaobabAuthenticationController(BaobabAuthenticationGateway provider, BaobabSessionStore sessions, LoginRateLimiter limits,
            org.springframework.beans.factory.ObjectProvider<BaobabCredentialManager> credentials, BaobabSecurityService security, AuthorizedDocumentWriter writer) {
        this.provider = provider; this.sessions = sessions;
        this.limits = limits;
        this.credentials = credentials;
        this.security = security; this.writer = writer;
    }
    @PostMapping("/login")
    public ResponseEntity<?> login(@RequestBody LoginRequest request, HttpServletRequest servletRequest,
            @RequestHeader(value = BaobabConstants.HEADER_TENANT, defaultValue = BaobabConstants.DEFAULT_TENANT) String tenant) {
        AuditExecutionContext.action(com.baobab.core.audit.AuditFields.AUTH_LOGIN,AuditCategory.SECURITY);
        if (request.username() == null || request.username().isBlank() || request.username().length() > 254
                || ((request.password() == null || request.password().isEmpty())
                    && !provider.current().capabilities().contains(BaobabAuthenticationProvider.Capability.PASSWORDLESS_LOGIN))
                || (request.password() != null && request.password().length() > 1024)
                || tenant.isBlank() || tenant.length() > 100) {
            return BaobabProblem.response(HttpStatus.BAD_REQUEST, "Username/email, password and tenant are required", "ERR-VAL-001");
        }
        try {
            var decision = limits.account(tenant, request.username());
            if (!decision.allowed()) return ResponseEntity.status(429).header("Cache-Control", "no-store")
                    .header("Retry-After", Long.toString(decision.retryAfterSeconds()))
                    .body(BaobabProblem.of(HttpStatus.TOO_MANY_REQUESTS, "Too many sign-in attempts. Try again later.", "ERR-HTTP-429"));
            BaobabAuthenticatedUser user = provider.authenticate(new BaobabAuthenticationRequest(tenant,
                    request.username().trim(), request.password(), request.factors()));
            if (user == null || !tenant.equals(user.tenantId()) || !security.isInteractiveLoginEnabled(user)) return denied();
            BaobabSessionStore.LoginSession session = sessions.issue(user);
            AuditExecutionContext.identity(user.tenantId(),user.username(),AuditActorKind.USER);
            return ResponseEntity.ok().header("Cache-Control", "no-store")
                    .header(HttpHeaders.SET_COOKIE, BaobabSessionCookie.issue(servletRequest, session.accessToken(), sessions.maxLifetime()))
                    .body(session);
        } catch (BaobabSignInChallenge challenge) {
            AuditExecutionContext.current().ifPresent(context->context.outcome=AuditOutcome.CHALLENGED);
            var problem = BaobabProblem.of(HttpStatus.UNAUTHORIZED, "Sign-in needs another step", "ERR-AUTH-001");
            problem.setProperty("challenge", challenge.challenge());
            problem.setProperty("details", challenge.details());
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).header("Cache-Control", "no-store").body(problem);
        } catch (com.baobab.core.exception.BaobabAuthenticationException exception) {
            if (exception.getReason() == com.baobab.core.exception.BaobabAuthenticationException.Reason.INVALID_CREDENTIALS) return denied();
            return ResponseEntity.status(exception.getStatusCode()).header("Cache-Control", "no-store").body(BaobabProblem.of(HttpStatus.valueOf(exception.getStatusCode()),
                    "Authentication could not be completed", exception.getErrorCode()));
        } catch (AuthenticationServiceException exception) {
            return BaobabProblem.response(HttpStatus.SERVICE_UNAVAILABLE, "Authentication is temporarily unavailable", "ERR-AUTH-003");
        } catch (AuthenticationException exception) { return denied(); }
        catch (RuntimeException exception) {
            // Do not log upstream errors: their messages can contain credentials or response bodies.
            return BaobabProblem.response(HttpStatus.SERVICE_UNAVAILABLE, "Authentication is temporarily unavailable", "ERR-AUTH-003");
        }
    }
    /** The signed-in user changes their own password; attempts count towards the sign-in limit. */
    @PostMapping("/password")
    public ResponseEntity<?> changePassword(Authentication authentication, @RequestBody PasswordChange request, HttpServletRequest servletRequest,
            @RequestHeader(value = "Authorization", defaultValue = "") String authorization) {
        if (authentication == null || !(authentication.getPrincipal() instanceof BaobabAuthenticatedUser user)) return denied();
        AuditExecutionContext.action(com.baobab.core.audit.AuditFields.AUTH_PASSWORD_CHANGED,AuditCategory.SECURITY);
        BaobabCredentialManager manager = credentials.getIfAvailable();
        boolean providerPassword = provider.current().capabilities().contains(BaobabAuthenticationProvider.Capability.CHANGE_PASSWORD);
        if (!providerPassword && (manager == null || !java.util.Set.of("custom","spring").contains(provider.current().source()))) return managedElsewhere();
        var decision = limits.account(user.tenantId(), user.username());
        if (!decision.allowed()) return ResponseEntity.status(429).header("Retry-After", Long.toString(decision.retryAfterSeconds()))
                .body(BaobabProblem.of(HttpStatus.TOO_MANY_REQUESTS, "Too many attempts. Try again later.", "ERR-HTTP-429"));
        if (providerPassword) provider.current().changePassword(user.tenantId(), user.username(), request.currentPassword(), request.newPassword());
        else manager.changePassword(user.tenantId(), user.username(), request.currentPassword(), request.newPassword());
        tellPasswordChanged(user.email(), "by you");
        if (!Boolean.TRUE.equals(user.metadata().get(com.baobab.server.auth.LocalBaobabCredentials.PASSWORD_CHANGE_REQUIRED)))
            return ResponseEntity.noContent().build();
        // The limited session ends; a full one replaces it, so the user carries on without signing in again.
        String token = authorization.startsWith("Bearer ") ? authorization.substring("Bearer ".length())
                : BaobabSessionCookie.read(servletRequest).orElse(null);
        if (token != null) sessions.revoke(token);
        var metadata = new java.util.LinkedHashMap<>(user.metadata());
        metadata.remove(com.baobab.server.auth.LocalBaobabCredentials.PASSWORD_CHANGE_REQUIRED);
        BaobabSessionStore.LoginSession session = sessions.issue(new BaobabAuthenticatedUser(user.id(), user.username(), user.email(),
                user.displayName(), user.tenantId(), user.roles(), metadata));
        return ResponseEntity.ok().header("Cache-Control", "no-store")
                .header(HttpHeaders.SET_COOKIE, BaobabSessionCookie.issue(servletRequest, session.accessToken(), sessions.maxLifetime()))
                .body(session);
    }

    /** Someone allowed to edit users sets another user's password: a new account, or a reset. */
    @PutMapping("/users/{username}/password")
    public ResponseEntity<?> setPassword(@PathVariable String username, @RequestBody PasswordSet request) {
        AuditExecutionContext.action(com.baobab.core.audit.AuditFields.AUTH_PASSWORD_RESET,AuditCategory.SECURITY);
        if (!security.hasDocumentPermission(BaobabConstants.Resources.USER, "WRITE"))
            return BaobabProblem.response(HttpStatus.FORBIDDEN, "You may not set passwords for users", "ERR-AUTH-002");
        BaobabCredentialManager manager = credentials.getIfAvailable();
        boolean providerPassword = provider.current().capabilities().contains(BaobabAuthenticationProvider.Capability.SET_PASSWORD);
        if (!providerPassword && (manager == null || !java.util.Set.of("custom","spring").contains(provider.current().source()))) return managedElsewhere();
        if (writer.find(BaobabConstants.Resources.USER, username).isEmpty()) throw new com.baobab.core.exception.BaobabNotFoundException("User",username);
        if (request.requireChange() && manager == null)
            throw new com.baobab.core.exception.BaobabValidationException("This deployment cannot ask users for a new password at sign-in");
        if (providerPassword) provider.current().setPassword(TenantContext.requireTenantId(), username, request.password());
        else manager.setPassword(TenantContext.requireTenantId(), username, request.password());
        if (request.requireChange()) manager.requirePasswordChange(TenantContext.requireTenantId(), username);
        // A new account's first password is not news to its owner; a reset is.
        else tellPasswordChanged(username, "by an administrator");
        return ResponseEntity.noContent().build();
    }

    /** Tells the person; the password stays changed even if the notification cannot be recorded. */
    private static void tellPasswordChanged(String email, String how) {
        try {
            com.baobab.core.Baobab.notify(com.baobab.core.notification.SystemEvents.PASSWORD_CHANGED)
                    .to(com.baobab.core.notification.Recipient.user(email))
                    .data("email", email).data("how", how).mandatory().send();
        } catch (RuntimeException failure) {
            org.slf4j.LoggerFactory.getLogger(BaobabAuthenticationController.class)
                    .warn("Password change notice not recorded: {}", failure.getClass().getSimpleName());
        }
    }

    private static ResponseEntity<?> managedElsewhere() {
        return BaobabProblem.response(HttpStatus.NOT_IMPLEMENTED,
                "Passwords are managed by the identity provider this deployment signs in with", "ERR-HTTP-501");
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
        AuditExecutionContext.action(com.baobab.core.audit.AuditFields.AUTH_LOGOUT,AuditCategory.SECURITY);
        String token = authorization.startsWith("Bearer ") ? authorization.substring("Bearer ".length())
                : BaobabSessionCookie.read(servletRequest).orElse(null);
        if (token == null) return denied();
        try { sessions.revoke(token); }
        catch (RuntimeException exception) {
            return BaobabProblem.response(HttpStatus.SERVICE_UNAVAILABLE, "Authentication is temporarily unavailable", "ERR-AUTH-003");
        }
        return ResponseEntity.noContent().header(HttpHeaders.SET_COOKIE, BaobabSessionCookie.clear(servletRequest)).build();
    }
    private ResponseEntity<?> denied() {
        return BaobabProblem.response(HttpStatus.UNAUTHORIZED, "Invalid credentials or identity", "ERR-AUTH-001");
    }
    public record LoginRequest(@JsonAlias("email") String username, String password, Map<String, String> factors) {
        @Override public String toString() { return "LoginRequest[credentials=[REDACTED]]"; }
    }
    public record PasswordChange(@JsonAlias("current_password") String currentPassword,
                                 @JsonAlias("new_password") String newPassword) {
        @Override public String toString() { return "PasswordChange[REDACTED]"; }
    }
    public record PasswordSet(String password, @JsonAlias("require_change") boolean requireChange) {
        @Override public String toString() { return "PasswordSet[REDACTED]"; }
    }
}
