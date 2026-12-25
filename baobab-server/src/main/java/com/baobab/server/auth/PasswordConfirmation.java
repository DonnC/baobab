package com.baobab.server.auth;

import com.baobab.core.exception.BaobabPermissionDeniedException;
import com.baobab.core.security.BaobabAuthenticatedUser;
import com.baobab.core.security.BaobabAuthenticationRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Component;

/**
 * A signed-in person proving it is still them before a sensitive change, by entering their password again. Attempts
 * count towards the same limit as signing in, and the password is checked by whatever signs people in.
 */
@Component
@RequiredArgsConstructor
public class PasswordConfirmation {

    private final BaobabAuthenticationGateway gateway;
    private final LoginRateLimiter limits;

    /** Returns when the password is the signed-in person's; otherwise refuses without saying more. */
    public void confirm(Authentication authentication, String password) {
        if (authentication == null || !(authentication.getPrincipal() instanceof BaobabAuthenticatedUser user))
            throw new BaobabPermissionDeniedException("Sign in again to do this.");
        LoginRateLimiter.Decision decision = limits.passwordCheck(user.tenantId(), user.username());
        if (!decision.allowed()) throw new TooManyAttemptsException(decision.retryAfterSeconds());
        if (password == null || password.isEmpty()) throw new BaobabPermissionDeniedException("Enter your password to confirm.");
        BaobabAuthenticatedUser checked;
        try {
            checked = gateway.authenticate(new BaobabAuthenticationRequest(user.tenantId(), user.username(), password));
        } catch (RuntimeException wrong) { // AuthenticationException included
            throw new BaobabPermissionDeniedException("That password is not right.");
        }
        if (checked == null || !user.username().equalsIgnoreCase(checked.username()))
            throw new BaobabPermissionDeniedException("That password is not right.");
    }
}
