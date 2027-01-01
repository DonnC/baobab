package com.baobab.server.auth;

import com.baobab.core.Baobab;
import com.baobab.core.notification.Recipient;
import com.baobab.core.notification.SystemEvents;
import com.baobab.core.security.BaobabAuthenticatedUser;
import com.baobab.core.security.BaobabAuthenticationProvider;
import com.baobab.core.security.BaobabCredentialManager;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/** A signed-in person choosing a new password, through the API or the sign-in page. */
@Component
@RequiredArgsConstructor
@Slf4j
public class PasswordChanges {

    private final BaobabAuthenticationGateway provider;
    private final ObjectProvider<BaobabCredentialManager> credentials;
    private final BaobabSignIn signIn;
    private final LoginRateLimiter limits;
    private final ObjectProvider<BaobabIdentityUsers> identities;

    /** Whether passwords are Baobab's or its provider's to change, not an identity server's. */
    public boolean supported() {
        return byProvider() || (credentials.getIfAvailable() != null && Set.of("custom", "spring").contains(provider.current().source()));
    }

    /**
     * Whether this account's password is Baobab's to change. Under a directory, accounts it has not linked keep a
     * Baobab password (administrator, developers, service accounts), so those can still be changed and reset.
     */
    public boolean supportedFor(String username) {
        if (supported()) return true;
        var identities = this.identities.getIfAvailable();
        return credentials.getIfAvailable() != null && provider.current() instanceof NativeAdAuthenticationProvider
                && identities != null && !identities.isLinked(username);
    }

    /**
     * Changes the password and signs the person out everywhere else. Attempts count towards the sign-in limit.
     *
     * @return the full session that replaces one limited to changing the password, if it was one
     */
    public Optional<BaobabSignIn.LoginSession> change(Authentication authentication, String current, String chosen,
            HttpServletRequest request, HttpServletResponse response) {
        BaobabAuthenticatedUser user = (BaobabAuthenticatedUser) authentication.getPrincipal();
        LoginRateLimiter.Decision decision = limits.passwordCheck(user.tenantId(), user.username());
        if (!decision.allowed()) {
            throw new TooManyAttemptsException(decision.retryAfterSeconds());
        }
        if (byProvider()) {
            provider.current().changePassword(user.tenantId(), user.username(), current, chosen);
        } else {
            credentials.getObject().changePassword(user.tenantId(), user.username(), current, chosen);
        }
        tellOwner(user.email(), "by you");
        HttpSession session = request.getSession(false);
        signIn.endSessions(user.tenantId(), user.username(), session == null ? null : session.getId());
        if (session == null || !required(user)) {
            return Optional.empty();
        }
        Map<String, Object> metadata = new LinkedHashMap<>(user.metadata());
        metadata.remove(LocalBaobabCredentials.PASSWORD_CHANGE_REQUIRED);
        return Optional.of(signIn.renew(authentication, new BaobabAuthenticatedUser(user.id(), user.username(), user.email(),
                user.displayName(), user.tenantId(), user.roles(), metadata), request, response));
    }

    /** Whether the person must choose a new password before anything else. */
    public static boolean required(BaobabAuthenticatedUser user) {
        return Boolean.TRUE.equals(user.metadata().get(LocalBaobabCredentials.PASSWORD_CHANGE_REQUIRED));
    }

    /** Tells the person; the password stays changed even if the notification cannot be recorded. */
    public static void tellOwner(String email, String how) {
        try {
            Baobab.notify(SystemEvents.PASSWORD_CHANGED).to(Recipient.user(email))
                    .data("email", email).data("how", how).mandatory().send();
        } catch (RuntimeException failure) {
            log.warn("Password change notice not recorded: {}", failure.getClass().getSimpleName());
        }
    }

    private boolean byProvider() {
        return provider.current().capabilities().contains(BaobabAuthenticationProvider.Capability.CHANGE_PASSWORD);
    }
}
