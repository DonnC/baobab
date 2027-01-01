package com.baobab.server.auth;

import com.baobab.core.security.BaobabAuthenticatedUser;
import com.baobab.core.security.BaobabSecurityService;
import com.baobab.core.security.BaobabSignInEvent;
import com.baobab.core.security.BaobabTokenAuthenticator;
import com.baobab.core.utils.BaobabConstants;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpHeaders;
import org.springframework.security.authentication.AbstractAuthenticationToken;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.oauth2.server.resource.authentication.BearerTokenAuthenticationToken;
import org.springframework.security.web.authentication.AuthenticationConverter;
import org.springframework.security.web.authentication.www.BasicAuthenticationConverter;

import java.util.List;
import java.util.Optional;
import java.util.function.Supplier;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

/**
 * Credentials a request brings itself: a machine client's id and secret, in their headers or as Basic, or a Bearer
 * token an app's {@link BaobabTokenAuthenticator} knows. Nothing is kept between requests.
 */
public class ApiCredentials implements AuthenticationConverter, AuthenticationManager {

    private static final String BEARER = "Bearer ";
    private static final String REFUSED_TOKEN = "Invalid or expired session";

    private final BasicAuthenticationConverter basic = new BasicAuthenticationConverter();
    private final BaobabSecurityService security;
    /** Asked on every request: installed apps add theirs after startup. */
    private final Supplier<List<BaobabTokenAuthenticator>> tokenAuthenticators;

    private final LoginRateLimiter limits;
    private SignInEvents events;

    /** Publishes failed and blocked API secrets as sign-in events; accepted ones are not, as every request sends one. */
    public void events(SignInEvents events) {
        this.events = events;
    }

    public ApiCredentials(BaobabSecurityService security, Supplier<List<BaobabTokenAuthenticator>> tokenAuthenticators) {
        this(security, tokenAuthenticators, null);
    }
    public ApiCredentials(BaobabSecurityService security, Supplier<List<BaobabTokenAuthenticator>> tokenAuthenticators, LoginRateLimiter limits) {
        this.security = security;
        this.tokenAuthenticators = tokenAuthenticators;
        this.limits = limits;
    }

    @Override
    public Authentication convert(HttpServletRequest request) {
        if (!BaobabSessionIdResolver.hasCredentials(request)) {
            return null;
        }
        String authorization = request.getHeader(HttpHeaders.AUTHORIZATION);
        String clientId = request.getHeader(BaobabConstants.HEADER_CLIENT_ID);
        String clientSecret = request.getHeader(BaobabConstants.HEADER_CLIENT_SECRET);
        AbstractAuthenticationToken credentials = null;
        if (hasText(clientId) && hasText(clientSecret)) {
            credentials = UsernamePasswordAuthenticationToken.unauthenticated(clientId.trim(), clientSecret.trim());
        } else if (authorization != null && authorization.startsWith(BEARER) && clientId == null && clientSecret == null
                && authorization.length() > BEARER.length()) {
            credentials = new BearerTokenAuthenticationToken(authorization.substring(BEARER.length()));
        } else if (authorization != null) {
            credentials = basic.convert(request);
        }
        if (credentials == null || !hasText(credentials.getName())) {
            throw new BadCredentialsException("Credentials are incomplete, malformed or unsupported.");
        }
        credentials.setDetails(BaobabRequestTenant.of(request));
        return credentials;
    }

    @Override
    public Authentication authenticate(Authentication credentials) throws AuthenticationException {
        String tenant = (String) credentials.getDetails();
        return credentials instanceof BearerTokenAuthenticationToken bearer
                ? token(bearer.getToken(), tenant)
                : machineClient(credentials.getName(), String.valueOf(credentials.getCredentials()), tenant);
    }

    private Authentication token(String token, String tenant) {
        try {
            for (BaobabTokenAuthenticator authenticator : tokenAuthenticators.get()) {
                Optional<BaobabAuthenticatedUser> user = authenticator.authenticate(token, tenant);
                if (user.isPresent()) {
                    if (!tenant.equals(user.get().tenantId())) break;
                    return UsernamePasswordAuthenticationToken.authenticated(user.get(), null, List.of());
                }
            }
        } catch (RuntimeException refused) {
            throw new BadCredentialsException(REFUSED_TOKEN);
        }
        throw new BadCredentialsException(REFUSED_TOKEN);
    }

    private Authentication machineClient(String clientId, String secret, String tenant) {
        String address = clientAddress();
        // Guessing a secret stops after a few wrong tries from one address; the right secret is not counted.
        if (limits != null && limits.clientBlocked(tenant, address)) {
            if (events != null) events.publish(BaobabSignInEvent.Outcome.LOCKED, tenant, clientId,
                    BaobabSignInEvent.API_SECRET, "too many wrong API secrets");
            throw new BadCredentialsException("Too many wrong API secrets. Wait a minute and try again.");
        }
        var found = security.resolveMachineClientSnapshotCached(tenant, clientId, secret);
        if (found.isEmpty()) {
            if (limits != null) limits.clientFailure(tenant, address);
            if (events != null) events.publish(BaobabSignInEvent.Outcome.FAILED, tenant, clientId,
                    BaobabSignInEvent.API_SECRET, "invalid API secret");
            throw new BadCredentialsException("Machine-client credentials are invalid.");
        }
        var snapshot = found.get();
        return UsernamePasswordAuthenticationToken.authenticated(new MachineClient(snapshot.currentUser().email(), tenant, snapshot), null, List.of());
    }

    private static String clientAddress() {
        var attributes = RequestContextHolder.getRequestAttributes();
        return attributes instanceof ServletRequestAttributes servlet
                ? servlet.getRequest().getRemoteAddr() : "unknown";
    }

    private static boolean hasText(String value) {
        return value != null && !value.isBlank();
    }
}
