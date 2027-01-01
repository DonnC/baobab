package com.baobab.server.api;

import com.baobab.core.exception.BaobabErrors;
import com.baobab.core.security.*;
import com.baobab.core.audit.*;
import com.baobab.core.utils.BaobabConstants;
import com.baobab.server.auth.BaobabSignIn;
import com.baobab.server.auth.TooManyAttemptsException;
import com.baobab.server.auth.BaobabAuthenticationGateway;
import com.baobab.server.auth.PasswordChanges;
import com.fasterxml.jackson.annotation.JsonAlias;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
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
    private final BaobabSignIn signIn;
    private final PasswordChanges passwords;
    private final org.springframework.beans.factory.ObjectProvider<BaobabCredentialManager> credentials;
    private final BaobabSecurityService security;
    private final AuthorizedDocumentWriter writer;
    private final org.springframework.beans.factory.ObjectProvider<com.baobab.core.service.UserService> users;
    public BaobabAuthenticationController(BaobabAuthenticationGateway provider, BaobabSignIn signIn, PasswordChanges passwords,
            org.springframework.beans.factory.ObjectProvider<BaobabCredentialManager> credentials, BaobabSecurityService security, AuthorizedDocumentWriter writer,
            org.springframework.beans.factory.ObjectProvider<com.baobab.core.service.UserService> users) {
        this.users = users;
        this.provider = provider; this.signIn = signIn;
        this.passwords = passwords;
        this.credentials = credentials;
        this.security = security; this.writer = writer;
    }
    @PostMapping("/login")
    public ResponseEntity<?> login(@RequestBody LoginRequest request, HttpServletRequest servletRequest, HttpServletResponse servletResponse,
            @RequestHeader(value = BaobabConstants.HEADER_TENANT, defaultValue = BaobabConstants.DEFAULT_TENANT) String tenant) {
        AuditExecutionContext.action(com.baobab.core.audit.AuditFields.AUTH_LOGIN,AuditCategory.SECURITY);
        try {
            BaobabSignIn.LoginSession session = signIn.signIn(tenant, request.username(), request.password(), request.factors(),
                    servletRequest, servletResponse);
            AuditExecutionContext.identity(session.user().tenantId(),session.user().username(),AuditActorKind.USER);
            return ResponseEntity.ok().header("Cache-Control", "no-store").body(session);
        } catch (BaobabSignInChallenge challenge) {
            AuditExecutionContext.current().ifPresent(context->context.outcome=AuditOutcome.CHALLENGED);
            var problem = BaobabProblem.of(HttpStatus.UNAUTHORIZED, "Sign-in needs another step", BaobabErrors.NEXT_STEP);
            problem.setProperty("challenge", challenge.challenge());
            problem.setProperty("details", challenge.details());
            return refused(problem);
        } catch (TooManyAttemptsException blocked) {
            return tooMany(blocked);
        } catch (AuthenticationServiceException failure) {
            return refused(failure.getCause() instanceof com.baobab.core.exception.BaobabAuthenticationException cause
                    ? BaobabProblem.of(HttpStatus.valueOf(cause.getStatusCode()), failure.getMessage(), cause.code())
                    : BaobabProblem.of(HttpStatus.SERVICE_UNAVAILABLE, failure.getMessage(), BaobabErrors.SIGN_IN_DOWN));
        } catch (AuthenticationException exception) {
            return BaobabProblem.response(HttpStatus.UNAUTHORIZED, "The username or password is not right.", BaobabErrors.WRONG_SIGN_IN);
        }
    }

    private static ResponseEntity<?> tooMany(TooManyAttemptsException blocked) {
        return ResponseEntity.status(429).header("Cache-Control", "no-store")
                .header("Retry-After", Long.toString(blocked.retryAfterSeconds()))
                .body(BaobabProblem.of(HttpStatus.TOO_MANY_REQUESTS, blocked.getMessage(), BaobabErrors.TOO_MANY));
    }

    private static ResponseEntity<?> refused(org.springframework.http.ProblemDetail problem) {
        return ResponseEntity.status(problem.getStatus()).header("Cache-Control", "no-store").body(problem);
    }
    /** The signed-in user changes their own password; attempts count towards the sign-in limit. */
    @PostMapping("/password")
    public ResponseEntity<?> changePassword(Authentication authentication, @RequestBody PasswordChange request, HttpServletRequest servletRequest,
            HttpServletResponse servletResponse) {
        if (authentication == null || !(authentication.getPrincipal() instanceof BaobabAuthenticatedUser user)) return denied();
        AuditExecutionContext.action(com.baobab.core.audit.AuditFields.AUTH_PASSWORD_CHANGED,AuditCategory.SECURITY);
        if (!passwords.supportedFor(user.username())) return managedElsewhere();
        try {
            // A session limited to this change becomes a full one, so the user carries on without signing in again.
            var session = passwords.change(authentication, request.currentPassword(), request.newPassword(), servletRequest, servletResponse);
            return session.isEmpty() ? ResponseEntity.noContent().build()
                    : ResponseEntity.ok().header("Cache-Control", "no-store").body(session.get());
        } catch (TooManyAttemptsException blocked) { return tooMany(blocked); }
    }

    /** Someone allowed to edit users sets another user's password: a new account, or a reset. */
    @PutMapping("/users/{username}/password")
    public ResponseEntity<?> setPassword(@PathVariable String username, @RequestBody PasswordSet request) {
        AuditExecutionContext.action(com.baobab.core.audit.AuditFields.AUTH_PASSWORD_RESET,AuditCategory.SECURITY);
        if (!security.hasDocumentPermission(BaobabConstants.Resources.USER, "WRITE"))
            return BaobabProblem.response(HttpStatus.FORBIDDEN, "You may not set passwords for users", BaobabErrors.NOT_ALLOWED);
        // Setting someone's password is acting as them: only for people whose roles you also hold.
        var userService = users.getIfAvailable();
        if (userService != null) userService.requireCanManage(username);
        BaobabCredentialManager manager = credentials.getIfAvailable();
        boolean providerPassword = provider.current().capabilities().contains(BaobabAuthenticationProvider.Capability.SET_PASSWORD);
        if (!providerPassword && (manager == null || !passwords.supportedFor(username))) return managedElsewhere();
        if (writer.find(BaobabConstants.Resources.USER, username).isEmpty()) throw new com.baobab.core.exception.BaobabNotFoundException("User",username);
        if (request.requireChange() && manager == null)
            throw new com.baobab.core.exception.BaobabValidationException("This deployment cannot ask users for a new password at sign-in");
        if (providerPassword) provider.current().setPassword(TenantContext.requireTenantId(), username, request.password());
        else manager.setPassword(TenantContext.requireTenantId(), username, request.password());
        signIn.endSessions(TenantContext.requireTenantId(), username, null);
        if (request.requireChange()) manager.requirePasswordChange(TenantContext.requireTenantId(), username);
        // A new account's first password is not news to its owner; a reset is.
        else PasswordChanges.tellOwner(username, "by an administrator");
        return ResponseEntity.noContent().build();
    }

    private static ResponseEntity<?> managedElsewhere() {
        return BaobabProblem.response(HttpStatus.NOT_IMPLEMENTED,
                "Passwords are managed by the identity provider this deployment signs in with", BaobabErrors.NOT_OFFERED);
    }

    @GetMapping("/me")
    public ResponseEntity<?> me(Authentication authentication) {
        if (authentication == null || !(authentication.getPrincipal() instanceof BaobabAuthenticatedUser user)) return denied();
        return ResponseEntity.ok().header("Cache-Control", "no-store").body(user);
    }
    @PostMapping("/logout")
    public ResponseEntity<?> logout(Authentication authentication, HttpServletRequest servletRequest) {
        if (authentication == null || !(authentication.getPrincipal() instanceof BaobabAuthenticatedUser)) return denied();
        AuditExecutionContext.action(com.baobab.core.audit.AuditFields.AUTH_LOGOUT,AuditCategory.SECURITY);
        signIn.signOut(servletRequest);
        return ResponseEntity.noContent().build();
    }
    private ResponseEntity<?> denied() {
        return BaobabProblem.response(HttpStatus.UNAUTHORIZED, "Invalid credentials or identity", BaobabErrors.SIGNED_OUT);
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
