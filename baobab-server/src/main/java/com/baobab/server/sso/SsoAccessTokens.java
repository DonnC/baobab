package com.baobab.server.sso;

import com.baobab.core.security.BaobabAuthenticatedUser;
import com.baobab.core.security.BaobabTokenAuthenticator;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.core.OAuth2AccessToken;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.security.oauth2.server.authorization.OAuth2Authorization;
import org.springframework.security.oauth2.server.authorization.OAuth2AuthorizationService;

import java.security.Principal;
import java.util.Optional;

/** Lets an application that may use the API call it as the person who signed in, until they take that back. */
@RequiredArgsConstructor
class SsoAccessTokens implements BaobabTokenAuthenticator {

    private final JwtDecoder decoder;
    private final OAuth2AuthorizationService authorizations;
    private final ConnectedAppService apps;
    private final SsoPeople people;

    @Override
    public Optional<BaobabAuthenticatedUser> authenticate(String token, String tenantId) {
        String id;
        org.springframework.security.oauth2.jwt.Jwt jwt;
        try {
            jwt = token.chars().filter(character -> character == '.').count() == 2 ? decoder.decode(token) : null;
            id = jwt == null ? null : jwt.getClaimAsString(SsoClaims.AUTHORIZATION);
        } catch (JwtException notOurs) {
            return Optional.empty();
        }
        String service = jwt == null ? null : jwt.getClaimAsString(SsoClaims.SERVICE_CLIENT);
        if (id == null && service != null) {
            // A Server app calling as itself: its service user, as long as the app and that user may still act.
            String subject = jwt.getSubject();
            return apps.byClientId(service).flatMap(people::serviceUser)
                    .filter(user -> user.id().equals(subject) && user.tenantId().equals(tenantId));
        }
        OAuth2Authorization authorization = id == null ? null : authorizations.findById(id);
        OAuth2Authorization.Token<OAuth2AccessToken> access = authorization == null ? null : authorization.getAccessToken();
        if (access == null || !access.isActive() || !access.getToken().getTokenValue().equals(token)
                || !access.getToken().getScopes().contains(ConnectedAppService.API)) {
            return Optional.empty();
        }
        Authentication principal = authorization.getAttribute(Principal.class.getName());
        return apps.byClientId(authorization.getRegisteredClientId())
                .flatMap(app -> people.current(people.read(principal), app))
                .filter(user -> user.tenantId().equals(tenantId));
    }
}
