package com.baobab.server.sso;

import com.baobab.core.document.ConnectedApp;
import java.time.Instant;
import lombok.RequiredArgsConstructor;
import org.springframework.security.oauth2.core.AuthorizationGrantType;
import org.springframework.security.oauth2.core.ClientAuthenticationMethod;
import org.springframework.security.oauth2.core.oidc.OidcScopes;
import org.springframework.security.oauth2.server.authorization.client.RegisteredClient;
import org.springframework.security.oauth2.server.authorization.client.RegisteredClientRepository;
import org.springframework.security.oauth2.server.authorization.settings.ClientSettings;
import org.springframework.security.oauth2.server.authorization.settings.TokenSettings;

/** Spring's view of the Connected App documents. */
@RequiredArgsConstructor
class ConnectedAppClients implements RegisteredClientRepository {

    private final ConnectedAppService apps;
    private final SsoProperties settings;

    /** Apps are saved as documents. */
    @Override
    public void save(RegisteredClient client) {
        throw new UnsupportedOperationException("Connected apps are saved as documents");
    }

    /** Also a disabled app: what it was given must still be readable, to be taken back. */
    @Override
    public RegisteredClient findById(String id) {
        return apps.byClientId(id).map(this::client).orElse(null);
    }

    @Override
    public RegisteredClient findByClientId(String clientId) {
        return apps.byClientId(clientId).filter(app -> Boolean.TRUE.equals(app.getEnabled())).map(this::client).orElse(null);
    }

    private static String secrets(ConnectedApp app) {
        if (app.getClientSecretHash() == null) return "none";
        String previous = app.previousSecretInUse(Instant.now());
        return previous == null ? app.getClientSecretHash() : app.getClientSecretHash() + OverlapSecrets.SEPARATOR + previous;
    }

    private RegisteredClient client(ConnectedApp app) {
        boolean serviceOnly = ConnectedAppService.serviceOnly(app);
        RegisteredClient.Builder client = RegisteredClient.withId(app.getClientId())
                .clientId(app.getClientId())
                .clientName(app.getAppName())
                .redirectUris(uris -> uris.addAll(app.returnAddresses()))
                .postLogoutRedirectUris(uris -> uris.addAll(app.signOutAddresses()))
                .scope(OidcScopes.OPENID)
                .scopes(scopes -> scopes.addAll(app.allowedScopes()))
                .clientSettings(ClientSettings.builder().requireProofKey(true)
                        .requireAuthorizationConsent(!Boolean.FALSE.equals(app.getAskConsent())).build())
                .tokenSettings(TokenSettings.builder().accessTokenTimeToLive(settings.accessTokenLifetime())
                        .refreshTokenTimeToLive(settings.refreshTokenLifetime()).reuseRefreshTokens(false).build());
        if (!serviceOnly) {
            // People sign in through it; an app used only by services has no return address and no sign-in.
            client.authorizationGrantType(AuthorizationGrantType.AUTHORIZATION_CODE).authorizationGrantType(AuthorizationGrantType.REFRESH_TOKEN);
        }
        if (app.publicClient()) {
            return client.clientAuthenticationMethod(ClientAuthenticationMethod.NONE).build();
        }
        if (app.serviceUser() != null) {
            // It may also call Baobab as itself, as its service user.
            client.authorizationGrantType(AuthorizationGrantType.CLIENT_CREDENTIALS);
        }
        return client.clientAuthenticationMethod(ClientAuthenticationMethod.CLIENT_SECRET_BASIC)
                .clientAuthenticationMethod(ClientAuthenticationMethod.CLIENT_SECRET_POST)
                // Until it has a secret, no password matches. While the previous secret still works, both are given.
                .clientSecret(secrets(app))
                .build();
    }
}
