package com.baobab.server.auth;

import com.baobab.core.Baobab;
import com.baobab.core.audit.AuditRecorder;
import com.baobab.core.exception.BaobabConfirmationRequiredException;
import com.baobab.core.exception.BaobabPermissionDeniedException;
import com.baobab.core.security.BaobabConfirmations;
import com.baobab.core.utils.BaobabConstants;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;

/**
 * Recent confirmation of who the signed-in person is. The password is entered on Baobab's own confirmation page and
 * checked like a sign-in, with the same limit on attempts; the session then counts as confirmed for the minutes System
 * Settings allows. Only the server knows: the session row holds the time, the browser holds nothing new.
 */
@Component
public class IdentityConfirmation implements BaobabConfirmations {
    /** Session attribute: epoch milliseconds until which the session counts as confirmed. */
    static final String CONFIRMED_UNTIL = "baobab.confirmed.until";
    static final String MINUTES_FIELD = "confirmation_minutes";
    static final int DEFAULT_MINUTES = 5;
    static final int MOST_MINUTES = 15;

    private final PasswordConfirmation passwords;
    private final AuditRecorder audit;
    private final Clock clock;

    @org.springframework.beans.factory.annotation.Autowired
    public IdentityConfirmation(PasswordConfirmation passwords, AuditRecorder audit) {
        this(passwords, audit, Clock.systemUTC());
    }

    IdentityConfirmation(PasswordConfirmation passwords, AuditRecorder audit, Clock clock) {
        this.passwords = passwords;
        this.audit = audit;
        this.clock = clock;
    }

    /** Checks the password and marks the session confirmed; returns until when. */
    public Instant confirm(String password) {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        HttpSession session = session();
        passwords.confirm(authentication, password);
        Instant until = clock.instant().plus(Duration.ofMinutes(minutes()));
        session.setAttribute(CONFIRMED_UNTIL, until.toEpochMilli());
        audit.record("identity.confirmed", BaobabConstants.Resources.USER, authentication.getName());
        return until;
    }

    @Override
    public void require() {
        if (until().isEmpty())
            throw new BaobabConfirmationRequiredException("Confirm it is you first: enter your password on the page that opens, then do it again.");
    }

    @Override
    public Optional<Instant> until() {
        Object value = session().getAttribute(CONFIRMED_UNTIL);
        if (!(value instanceof Number millis)) return Optional.empty();
        Instant until = Instant.ofEpochMilli(millis.longValue());
        // A shorter setting saved since applies at once; a longer one waits for the next confirmation.
        Instant capped = clock.instant().plus(Duration.ofMinutes(minutes()));
        if (until.isAfter(capped)) until = capped;
        return until.isAfter(clock.instant()) ? Optional.of(until) : Optional.empty();
    }

    /** The minutes a confirmation lasts: System Settings, from 1 to 15, 5 when unset. */
    int minutes() {
        Object value = Baobab.single(BaobabConstants.Resources.SYSTEM_SETTINGS).fieldValue(MINUTES_FIELD);
        try {
            int minutes = value == null ? DEFAULT_MINUTES : Integer.parseInt(value.toString().trim());
            return Math.max(1, Math.min(MOST_MINUTES, minutes));
        } catch (NumberFormatException wrong) {
            return DEFAULT_MINUTES;
        }
    }

    /** The signed-in browser session; programs signed in with a key or token have none and cannot confirm. */
    private static HttpSession session() {
        HttpServletRequest request = RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes attributes
                ? attributes.getRequest() : null;
        HttpSession session = request == null ? null : request.getSession(false);
        if (session == null)
            throw new BaobabPermissionDeniedException("Only someone signed in to Desk or a portal can do this, after confirming it is them.");
        return session;
    }
}
