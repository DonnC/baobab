package com.baobab.server.sso;

import com.baobab.core.document.ConnectedApp;
import com.baobab.core.security.BaobabAuthenticatedUser;
import com.baobab.core.security.BaobabTokenAuthenticator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.core.OAuth2AccessToken;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.security.oauth2.server.authorization.OAuth2Authorization;
import org.springframework.security.oauth2.server.authorization.OAuth2AuthorizationService;

import java.security.Principal;
import java.util.Optional;
import org.springframework.security.oauth2.server.authorization.OAuth2TokenType;

/** Lets an application that may use the API call it as the person who signed in, until they take that back. */
@RequiredArgsConstructor
class SsoAccessTokens implements BaobabTokenAuthenticator {

    private final JwtDecoder decoder;
    private final OAuth2AuthorizationService authorizations;
    private final ConnectedAppService apps;
    private final SsoPeople people;
    private final String audience;

    @Override
    public Optional<BaobabAuthenticatedUser> authenticate(String token, String tenantId) {
        String id;
        Jwt jwt;
        try {
            jwt = token.chars().filter(character -> character == '.').count() == 2 ? decoder.decode(token) : null;
            id = jwt == null ? null : jwt.getClaimAsString(SsoClaims.AUTHORIZATION);
            // A token made for another API (another audience) is not Baobab's to accept.
            if (jwt != null && (jwt.getAudience() == null || !jwt.getAudience().contains(audience))) return Optional.empty();
        } catch (JwtException notOurs) {
            return Optional.empty();
        }
        String service = jwt == null ? null : jwt.getClaimAsString(SsoClaims.SERVICE_CLIENT);
        if (id == null && service != null) {
            // A Server app calling as itself: the token must still be the one issued (revoking it ends it) and allow the
            // API, and the app and its service user must still be able to act.
            OAuth2Authorization issued = authorizations.findByToken(token, OAuth2TokenType.ACCESS_TOKEN);
            OAuth2Authorization.Token<OAuth2AccessToken> held = issued == null ? null : issued.getAccessToken();
            if (held == null || !held.isActive() || !held.getToken().getTokenValue().equals(token)
                    || !service.equals(issued.getRegisteredClientId()) || !allowsApi(held.getToken().getScopes())) {
                return Optional.empty();
            }
            String subject = jwt.getSubject();
            Set<String> scopes = held.getToken().getScopes();
            return apps.byClientId(service).flatMap(app -> people.serviceUser(app).map(user -> through(user, app, CLIENT_CREDENTIALS,
                            ConnectedAppService.readsOnly(scopes == null || scopes.isEmpty() ? app.allowedScopes() : scopes))))
                    .filter(user -> user.id().equals(subject) && user.tenantId().equals(tenantId));
        }
        OAuth2Authorization authorization = id == null ? null : authorizations.findById(id);
        OAuth2Authorization.Token<OAuth2AccessToken> access = authorization == null ? null : authorization.getAccessToken();
        if (access == null || !access.isActive() || !access.getToken().getTokenValue().equals(token)
                || !allowsApi(access.getToken().getScopes()) || access.getToken().getScopes().isEmpty()) {
            return Optional.empty();
        }
        Authentication principal = authorization.getAttribute(Principal.class.getName());
        return apps.byClientId(authorization.getRegisteredClientId())
                .flatMap(app -> people.current(people.read(principal), app).map(user -> through(user, app, AUTHORIZATION_CODE,
                        ConnectedAppService.readsOnly(access.getToken().getScopes()))))
                .filter(user -> user.tenantId().equals(tenantId));
    }

    static final String CLIENT_CREDENTIALS = BaobabAuthenticatedUser.GRANT_CLIENT_CREDENTIALS;
    static final String AUTHORIZATION_CODE = "authorization_code";

    /**
     * A token asked for without scopes carries the app's own (its allowed scopes, which include the API, or it has no
     * service user); one asked for with narrower scopes must still name the API.
     */
    private static boolean allowsApi(Set<String> scopes) {
        return scopes == null || scopes.isEmpty() || scopes.contains(ConnectedAppService.API) || scopes.contains(ConnectedAppService.API_READ);
    }

    /** The identity, with the Connected App it came through, so the request and its audit can tell apps apart. */
    private static BaobabAuthenticatedUser through(BaobabAuthenticatedUser user, ConnectedApp app, String grant,
            boolean readOnly) {
        Map<String, Object> metadata = new LinkedHashMap<>(user.metadata());
        metadata.put(BaobabAuthenticatedUser.CONNECTED_APP_CLIENT, app.getClientId());
        metadata.put(BaobabAuthenticatedUser.CONNECTED_APP_NAME, app.getAppName());
        metadata.put(BaobabAuthenticatedUser.CONNECTED_APP_GRANT, grant);
        if (readOnly) metadata.put(BaobabAuthenticatedUser.CONNECTED_APP_READ_ONLY, true);
        if (!app.documentTypes().isEmpty()) metadata.put(BaobabAuthenticatedUser.CONNECTED_APP_DOCUMENTS, List.copyOf(app.documentTypes()));
        return new BaobabAuthenticatedUser(user.id(), user.username(), user.email(), user.displayName(), user.tenantId(), user.roles(), metadata);
    }
}
