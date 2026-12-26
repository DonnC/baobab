package com.baobab.server.sso;

import com.baobab.core.document.ConnectedApp;
import com.baobab.core.security.BaobabAuthenticatedUser;
import com.baobab.core.security.BaobabSecurityService;
import com.baobab.core.security.BaobabSecuritySnapshot;
import lombok.RequiredArgsConstructor;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import tools.jackson.databind.ObjectMapper;

import java.util.List;
import java.util.Optional;
import java.util.Set;

/** The people who sign in to other applications, always with the status and roles they have now. */
@RequiredArgsConstructor
class SsoPeople {

    private final BaobabSecurityService security;
    private final ObjectMapper mapper;
    private final com.baobab.core.service.DocumentService<com.baobab.core.document.BaobabDocument> documents;

    /**
     * The user a Server app acts as for its own calls, with today's roles: empty when the app is disabled, is not a
     * Server app, may not use the API, or its service user is missing, disabled or lacks the app's required role.
     * Interactive sign-in may be off for that user; it never signs in.
     */
    Optional<BaobabAuthenticatedUser> serviceUser(ConnectedApp app) {
        if (!Boolean.TRUE.equals(app.getEnabled()) || app.publicClient() || app.serviceUser() == null
                || !app.allowedScopes().contains(ConnectedAppService.API)) {
            return Optional.empty();
        }
        String tenant = app.getTenantId();
        return com.baobab.core.security.TenantContext.callAs(com.baobab.core.security.TenantContext.system(tenant), () -> user(app.serviceUser()))
                .map(user -> {
                    String email = String.valueOf(user.fieldValue("email"));
                    Object name = user.fieldValue("display_name");
                    return new BaobabAuthenticatedUser(user.getId().toString(), email, email, name == null ? email : name.toString(), tenant,
                            java.util.Set.of(), java.util.Map.of("source", BaobabSecurityService.LOCAL_IDENTITY_SOURCE));
                })
                .flatMap(user -> Optional.of(security.resolveAuthenticatedUserSnapshot(user)).filter(BaobabSecurityService::isActiveUser)
                        .map(active -> new BaobabAuthenticatedUser(user.id(), user.username(), user.email(), user.displayName(),
                                user.tenantId(), java.util.Set.copyOf(active.roles()), user.metadata())))
                .filter(user -> app.getRole() == null || holds(user, app.getRole().toString()));
    }

    /** A User by the value a link to it holds (its name or id), or by email. */
    private Optional<com.baobab.core.document.BaobabDocument> user(String key) {
        Optional<com.baobab.core.document.BaobabDocument> named = documents.getDocument(com.baobab.core.utils.BaobabConstants.Resources.USER, key);
        if (named.isPresent()) return named;
        if (key.contains("@")) {
            return documents.getList(com.baobab.core.utils.BaobabConstants.Resources.USER,
                    List.of(new com.baobab.core.persistence.FilterCriterion("email", com.baobab.core.persistence.SqlFilterOperator.EQ, key.toLowerCase(java.util.Locale.ROOT))), 1, 0)
                    .stream().findFirst();
        }
        try {
            java.util.UUID id = java.util.UUID.fromString(key);
            return documents.getList(com.baobab.core.utils.BaobabConstants.Resources.USER,
                    List.of(new com.baobab.core.persistence.FilterCriterion("id", com.baobab.core.persistence.SqlFilterOperator.EQ, id)), 1, 0).stream().findFirst();
        } catch (IllegalArgumentException notAnId) {
            return Optional.empty();
        }
    }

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
