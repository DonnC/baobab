package com.baobab.server.auth;

import com.baobab.core.audit.AuditExecutionContext;
import com.baobab.core.audit.BaobabReference;
import com.baobab.core.security.BaobabAuthenticatedUser;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextImpl;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.security.web.csrf.CsrfTokenRepository;
import org.springframework.session.FindByIndexNameSessionRepository;
import org.springframework.session.Session;

import java.time.Instant;
import java.util.Map;

/** Starts, renews and ends the Spring Session of someone who signs in through the API. */
public class BaobabSignIn {

    private final AuthenticationManager authentication;
    private final CsrfTokenRepository csrf;
    private final FindByIndexNameSessionRepository<? extends Session> sessions;
    private final ApplicationEventPublisher events;
    private final HttpSessionSecurityContextRepository contexts = new HttpSessionSecurityContextRepository();

    private final SignInEvents signInEvents;

    public BaobabSignIn(AuthenticationManager authentication, CsrfTokenRepository csrf,
            FindByIndexNameSessionRepository<? extends Session> sessions, ApplicationEventPublisher events,
            SignInEvents signInEvents) {
        this.signInEvents = signInEvents;
        this.events = events;
        this.authentication = authentication;
        this.csrf = csrf;
        this.sessions = sessions;
    }

    public LoginSession signIn(String tenant, String username, String password, Map<String, String> factors,
            HttpServletRequest request, HttpServletResponse response) {
        var credentials = UsernamePasswordAuthenticationToken.unauthenticated(username, password);
        credentials.setDetails(new SignInDetails(tenant, factors));
        Authentication authenticated = authentication.authenticate(credentials);
        // Without the details: they hold one-time codes, and a session is stored.
        return start(new UsernamePasswordAuthenticationToken(authenticated.getPrincipal(), null, authenticated.getAuthorities()),
                request, response);
    }

    /** Continues as {@code user} in a session with a new id, as after choosing a new password. */
    public LoginSession renew(Authentication current, BaobabAuthenticatedUser user,
            HttpServletRequest request, HttpServletResponse response) {
        return start(new UsernamePasswordAuthenticationToken(user, null, current.getAuthorities()), request, response);
    }

    /** Session attribute naming this sign-in in the activity log, where the session id must never appear. */
    public static final String ACTIVITY_SESSION = "baobab.activity.session";

    public void signOut(HttpServletRequest request) {
        HttpSession session = request.getSession(false);
        if (session != null) {
            Object context = session.getAttribute(HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY);
            session.invalidate();
            if (signInEvents != null && context instanceof SecurityContext security && security.getAuthentication() != null
                    && security.getAuthentication().getPrincipal() instanceof BaobabAuthenticatedUser user) {
                signInEvents.publish(com.baobab.core.security.BaobabSignInEvent.Outcome.SIGNED_OUT, user.tenantId(),
                        user.username(), com.baobab.core.security.BaobabSignInEvent.PASSWORD, "");
            }
        }
    }

    /** The user's sessions were ended on purpose, as after a new password; whatever else they opened ends too. */
    public record SessionsEnded(String tenant, String username) { }

    /** Ends the user's sessions on every server, except {@code keptSessionId} if given. */
    public void endSessions(String tenant, String username, String keptSessionId) {
        sessions.findByPrincipalName(username).forEach((id, session) -> {
            SecurityContext context = session.getAttribute(HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY);
            boolean sameTenant = context == null || context.getAuthentication() == null
                    || !(context.getAuthentication().getPrincipal() instanceof BaobabAuthenticatedUser user)
                    || tenant.equals(user.tenantId());
            if (sameTenant && !id.equals(keptSessionId)) {
                sessions.deleteById(id);
            }
        });
        events.publishEvent(new SessionsEnded(tenant, username));
        if (signInEvents != null) {
            signInEvents.publish(com.baobab.core.security.BaobabSignInEvent.Outcome.SESSIONS_ENDED, tenant, username,
                    com.baobab.core.security.BaobabSignInEvent.PASSWORD, "");
        }
    }

    private LoginSession start(Authentication authenticated, HttpServletRequest request, HttpServletResponse response) {
        // A session someone else could have planted in the browser must not become this user's.
        if (request.getSession(false) != null) {
            request.changeSessionId();
        }
        HttpSession session = request.getSession();
        String marker = BaobabReference.next();
        session.setAttribute(ACTIVITY_SESSION, marker);
        AuditExecutionContext.current().ifPresent(state -> state.session = marker);
        contexts.saveContext(new SecurityContextImpl(authenticated), request, response);
        csrf.saveToken(csrf.generateToken(request), request, response);
        return new LoginSession(session.getId(), "Bearer", Instant.now().plusSeconds(session.getMaxInactiveInterval()),
                (BaobabAuthenticatedUser) authenticated.getPrincipal());
    }

    /** What sign-in answers. A browser uses the cookie set with it; other clients send the token. */
    public record LoginSession(String accessToken, String tokenType, Instant expiresAt, BaobabAuthenticatedUser user) {
        @Override
        public String toString() {
            return "LoginSession[accessToken=[REDACTED], expiresAt=" + expiresAt + "]";
        }
    }
}
