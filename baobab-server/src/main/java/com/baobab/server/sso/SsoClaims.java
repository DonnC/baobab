package com.baobab.server.sso;

import java.util.ArrayList;
import org.springframework.security.oauth2.core.AuthorizationGrantType;

import com.baobab.core.document.ConnectedApp;
import com.baobab.core.security.BaobabAuthenticatedUser;
import com.baobab.core.security.BaobabSignInClaims;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.OAuth2ErrorCodes;
import org.springframework.security.oauth2.core.oidc.OidcUserInfo;
import org.springframework.security.oauth2.core.oidc.StandardClaimNames;
import org.springframework.security.oauth2.core.oidc.endpoint.OidcParameterNames;
import org.springframework.security.oauth2.server.authorization.OAuth2Authorization;
import org.springframework.security.oauth2.server.authorization.OAuth2TokenType;
import org.springframework.security.oauth2.server.authorization.token.JwtEncodingContext;
import org.springframework.security.oauth2.server.authorization.token.OAuth2TokenCustomizer;

import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

import java.security.Principal;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** What applications learn about a person. Each token is made only if they may still use the application. */
@RequiredArgsConstructor
class SsoClaims implements OAuth2TokenCustomizer<JwtEncodingContext> {

    /** The authorization an access token belongs to, so taking that back ends the token too. */
    static final String AUTHORIZATION = "authorization_id";
    /** On a token a Server app got for itself: its client id. Such tokens act as the app's service user. */
    static final String SERVICE_CLIENT = "service_client";

    private final ConnectedAppService apps;
    private final SsoPeople people;
    private final SigningKeys keys;
    private final List<BaobabSignInClaims> extra;
    private final ObjectMapper mapper;
    private final String audience;

    @Override
    public void customize(JwtEncodingContext context) {
        ConnectedApp app = app(context.getRegisteredClient().getClientId());
        if (AuthorizationGrantType.CLIENT_CREDENTIALS.equals(context.getAuthorizationGrantType())) {
            BaobabAuthenticatedUser service = people.serviceUser(app).orElseThrow(() -> new OAuth2AuthenticationException(new OAuth2Error(
                    OAuth2ErrorCodes.INVALID_CLIENT, "This application has no active service user, or may not use the API.", null)));
            context.getJwsHeader().keyId(keys.current());
            // Checked again on every call, so disabling the app or its service user stops the token at once.
            context.getClaims().subject(service.id()).claim("tenant", service.tenantId())
                    .claim(SERVICE_CLIENT, app.getClientId()).audience(audience(app));
            return;
        }
        BaobabAuthenticatedUser user = allowed(context.getPrincipal(), app, OAuth2ErrorCodes.INVALID_GRANT);
        context.getJwsHeader().keyId(keys.current());
        if (OidcParameterNames.ID_TOKEN.equals(context.getTokenType().getValue())) {
            context.getClaims().claims(claims -> claims.putAll(claims(user, app, context.getAuthorizedScopes())));
        } else if (OAuth2TokenType.ACCESS_TOKEN.equals(context.getTokenType())) {
            context.getClaims().subject(user.id()).claim("tenant", user.tenantId())
                    .claim(AUTHORIZATION, context.getAuthorization().getId()).audience(audience(app));
        }
    }

    /**
     * The app and Baobab's API. As an ArrayList: Spring stores the token's claims with the authorization and reads back
     * only plain collections.
     */
    private ArrayList<String> audience(ConnectedApp app) {
        return new ArrayList<>(List.of(app.getClientId(), audience));
    }

    OidcUserInfo userInfo(OAuth2Authorization authorization) {
        ConnectedApp app = app(authorization.getRegisteredClientId());
        Authentication principal = authorization.getAttribute(Principal.class.getName());
        BaobabAuthenticatedUser user = allowed(principal, app, OAuth2ErrorCodes.INVALID_TOKEN);
        return new OidcUserInfo(claims(user, app, authorization.getAuthorizedScopes()));
    }

    private ConnectedApp app(String clientId) {
        return apps.byClientId(clientId).orElseThrow(() ->
                new OAuth2AuthenticationException(new OAuth2Error(OAuth2ErrorCodes.INVALID_CLIENT)));
    }

    private BaobabAuthenticatedUser allowed(Authentication principal, ConnectedApp app, String refusal) {
        return people.current(people.read(principal), app).orElseThrow(() -> new OAuth2AuthenticationException(
                new OAuth2Error(refusal, "This person may no longer use the application.", null)));
    }

    private Map<String, Object> claims(BaobabAuthenticatedUser user, ConnectedApp app, Set<String> scopes) {
        Map<String, Object> claims = new LinkedHashMap<>();
        if (scopes.contains(ConnectedAppService.PROFILE)) {
            claims.put(StandardClaimNames.NAME, user.displayName());
            claims.put(StandardClaimNames.PREFERRED_USERNAME, user.username());
        }
        if (scopes.contains(ConnectedAppService.EMAIL) && user.email() != null) {
            claims.put(StandardClaimNames.EMAIL, user.email());
        }
        if (scopes.contains(ConnectedAppService.ROLES)) {
            claims.put("roles", user.roles().stream().sorted().toList());
        }
        extra.forEach(addition -> addition.add(user, app, scopes, claims));
        // Last, so nothing above can speak for another person. The id stays when an email address changes hands.
        claims.put(StandardClaimNames.SUB, user.id());
        claims.put("tenant", user.tenantId());
        // As plain values: Spring stores them with the authorization and reads back nothing else.
        return mapper.convertValue(claims, new TypeReference<LinkedHashMap<String, Object>>() { });
    }
}
