package com.baobab.server.auth;

import com.baobab.core.security.BaobabSignInEvent;

import com.baobab.core.exception.BaobabAuthenticationException;
import com.baobab.core.exception.BaobabValidationException;
import com.baobab.core.security.BaobabAuthenticatedUser;
import com.baobab.core.security.BaobabAuthenticationProvider;
import com.baobab.core.security.BaobabAuthenticationRequest;
import com.baobab.core.security.BaobabSecurityService;
import com.baobab.core.security.BaobabSignInChallenge;
import org.springframework.security.authentication.AuthenticationProvider;
import org.springframework.security.authentication.AuthenticationServiceException;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.core.authority.FactorGrantedAuthority;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

import java.util.List;
import java.util.Map;

/** Signs people in with the deployment's {@link BaobabAuthenticationProvider}, for Desk, the API and the sign-in page. */
public class SignInAuthenticationProvider implements AuthenticationProvider {

    private static final int MAX_USERNAME = 254;
    private static final int MAX_PASSWORD = 1024;
    private static final int MAX_TENANT = 100;

    private final BaobabAuthenticationGateway gateway;
    private final LoginRateLimiter limits;
    private final BaobabSecurityService security;
    private final ObjectMapper mapper;
    private final SignInEvents events;

    public SignInAuthenticationProvider(BaobabAuthenticationGateway gateway, LoginRateLimiter limits,
            BaobabSecurityService security, ObjectMapper mapper, SignInEvents events) {
        this.events = events;
        this.gateway = gateway;
        this.limits = limits;
        this.security = security;
        this.mapper = mapper;
    }

    @Override
    public boolean supports(Class<?> authentication) {
        return UsernamePasswordAuthenticationToken.class.isAssignableFrom(authentication);
    }

    @Override
    public Authentication authenticate(Authentication authentication) throws AuthenticationException {
        SignInDetails details = (SignInDetails) authentication.getDetails();
        String username = authentication.getName() == null ? "" : authentication.getName().trim();
        String password = (String) authentication.getCredentials();
        if (!complete(username, password, details.tenant())) {
            throw new BaobabValidationException("Username/email, password and tenant are required");
        }
        BaobabAuthenticatedUser user;
        try {
            LoginRateLimiter.Decision decision = limits.signIn(details.tenant(), username, clientAddress());
            if (!decision.allowed()) {
                outcome(BaobabSignInEvent.Outcome.LOCKED, details, username, "too many attempts");
                throw new TooManyAttemptsException(decision.retryAfterSeconds());
            }
            user = gateway.authenticate(new BaobabAuthenticationRequest(details.tenant(), username, password, details.factors()));
            if (user == null || !details.tenant().equals(user.tenantId()) || !security.isInteractiveLoginEnabled(user)) {
                outcome(BaobabSignInEvent.Outcome.FAILED, details, username, "invalid credentials");
                throw new BadCredentialsException("Invalid credentials or identity");
            }
        } catch (AuthenticationException | BaobabSignInChallenge refused) {
            throw refused;
        } catch (BaobabAuthenticationException refused) {
            if (refused.getReason() == BaobabAuthenticationException.Reason.INVALID_CREDENTIALS) {
                outcome(BaobabSignInEvent.Outcome.FAILED, details, username, "invalid credentials");
                throw new BadCredentialsException("Invalid credentials or identity");
            }
            if (refused.getReason() == BaobabAuthenticationException.Reason.ACCOUNT_BLOCKED) {
                outcome(BaobabSignInEvent.Outcome.FAILED, details, username, "account blocked");
                throw new AuthenticationServiceException(refused.getMessage(), refused);
            }
            outcome(BaobabSignInEvent.Outcome.FAILED, details, username, "sign-in unavailable");
            if (refused.getReason() == BaobabAuthenticationException.Reason.UNAVAILABLE) {
                throw new AuthenticationServiceException(refused.getMessage(), refused);
            }
            throw new AuthenticationServiceException("Authentication could not be completed", refused);
        } catch (RuntimeException failure) {
            // Not passed on as the cause: upstream messages can contain credentials or response bodies.
            outcome(BaobabSignInEvent.Outcome.FAILED, details, username, "sign-in unavailable");
            throw new AuthenticationServiceException("Authentication is temporarily unavailable");
        }
        outcome(BaobabSignInEvent.Outcome.SUCCEEDED, details, user.username(), "");
        return new UsernamePasswordAuthenticationToken(storable(user), null,
                List.of(FactorGrantedAuthority.fromAuthority(FactorGrantedAuthority.PASSWORD_AUTHORITY)));
    }

    private void outcome(BaobabSignInEvent.Outcome outcome, SignInDetails details, String username, String reason) {
        if (events != null) events.publish(outcome, details.tenant(), username, BaobabSignInEvent.PASSWORD, reason);
    }

    private boolean complete(String username, String password, String tenant) {
        boolean passwordless = (password == null || password.isEmpty())
                && gateway.current().capabilities().contains(BaobabAuthenticationProvider.Capability.PASSWORDLESS_LOGIN);
        return !username.isBlank() && username.length() <= MAX_USERNAME
                && (passwordless || (password != null && !password.isEmpty() && password.length() <= MAX_PASSWORD))
                && tenant != null && !tenant.isBlank() && tenant.length() <= MAX_TENANT;
    }

    /** A provider may put any object in the metadata; a session keeps it as plain values. */
    private BaobabAuthenticatedUser storable(BaobabAuthenticatedUser user) {
        Map<String, Object> metadata = mapper.convertValue(user.metadata(), new TypeReference<>() { });
        return new BaobabAuthenticatedUser(user.id(), user.username(), user.email(), user.displayName(), user.tenantId(),
                user.roles(), metadata);
    }
    private static String clientAddress() {
        var attributes = RequestContextHolder.getRequestAttributes();
        return attributes instanceof ServletRequestAttributes servlet
                ? servlet.getRequest().getRemoteAddr() : "unknown";
    }
}
