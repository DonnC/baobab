package com.baobab.server.sso;

import com.baobab.core.document.ConnectedApp;
import com.baobab.core.security.BaobabAuthenticatedUser;
import com.baobab.core.security.BaobabSecurityService;
import com.baobab.core.security.BaobabSecuritySnapshot;
import lombok.RequiredArgsConstructor;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import tools.jackson.databind.ObjectMapper;

import java.util.Optional;
import java.util.Set;

/** The people who sign in to other applications, always with the status and roles they have now. */
@RequiredArgsConstructor
class SsoPeople {

    private final BaobabSecurityService security;
    private final ObjectMapper mapper;

    /**
     * The same person in a form Spring stores with an authorization: the user name, and as plain text everything
     * needed to look them up again when their application asks for another token.
     */
    Authentication storable(Authentication signedIn) {
        BaobabAuthenticatedUser user = (BaobabAuthenticatedUser) signedIn.getPrincipal();
        var stored = new UsernamePasswordAuthenticationToken(user.username(), null, signedIn.getAuthorities());
        stored.setDetails(mapper.writeValueAsString(user));
        return stored;
    }

    /** Who {@link #storable} was made from, or null. */
    BaobabAuthenticatedUser read(Authentication stored) {
        return stored instanceof UsernamePasswordAuthenticationToken && stored.getDetails() instanceof String user
                ? mapper.readValue(user, BaobabAuthenticatedUser.class) : null;
    }

    /** The person with today's roles, or empty when they may no longer sign in. */
    Optional<BaobabAuthenticatedUser> current(BaobabAuthenticatedUser user) {
        return Optional.ofNullable(user).map(security::resolveAuthenticatedUserSnapshot)
                .filter(BaobabSecurityService::isActiveUser)
                .filter(active -> security.isInteractiveLoginEnabled(user))
                .map(active -> new BaobabAuthenticatedUser(user.id(), user.username(), user.email(), user.displayName(),
                        user.tenantId(), Set.copyOf(active.roles()), user.metadata()));
    }

    /** The person if they may use {@code app} now. */
    Optional<BaobabAuthenticatedUser> current(BaobabAuthenticatedUser user, ConnectedApp app) {
        if (!Boolean.TRUE.equals(app.getEnabled())) {
            return Optional.empty();
        }
        return current(user).filter(active -> app.getRole() == null || holds(active, app.getRole().toString()));
    }

    private boolean holds(BaobabAuthenticatedUser user, String roleId) {
        BaobabSecuritySnapshot snapshot = security.resolveAuthenticatedUserSnapshot(user);
        return snapshot.principals().contains(roleId);
    }
}
