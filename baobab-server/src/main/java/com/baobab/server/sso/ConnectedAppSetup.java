package com.baobab.server.sso;

import com.baobab.core.document.ConnectedApp;
import com.baobab.core.security.BaobabConnectedApps.AppSetup;
import com.baobab.core.security.BaobabConnectedApps.Example;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.servlet.support.ServletUriComponentsBuilder;

import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/** How to connect one application: its values, what is still missing, and examples to paste. */
@Component
class ConnectedAppSetup {
    private static final Set<String> HERE = Set.of("localhost", "127.0.0.1", "[::1]");

    private final SsoProperties settings;
    private final List<String> allowedOrigins;

    ConnectedAppSetup(SsoProperties settings, @Value("${baobab.security.allowed-origins:}") List<String> allowedOrigins) {
        this.settings = settings;
        this.allowedOrigins = allowedOrigins.stream().map(String::trim).toList();
    }

    AppSetup of(ConnectedApp app) {
        String issuer = issuer();
        List<String> scopes = new ArrayList<>(List.of("openid"));
        scopes.addAll(app.allowedScopes());
        String scope = String.join(" ", scopes);
        String back = app.returnAddresses().getFirst();
        List<Example> examples = app.publicClient()
                ? List.of(portal(issuer, app.getClientId()), values(issuer, app, scope, back))
                : List.of(springBoot(issuer, app.getClientId(), scope), node(issuer, app.getClientId(), scope, back),
                        python(issuer, app.getClientId(), scope, back), values(issuer, app, scope, back));
        return new AppSetup(issuer, issuer + "/.well-known/openid-configuration", app.getClientId(), scope,
                List.copyOf(app.returnAddresses()), problems(app, issuer), examples);
    }

    /** The address in the settings, or the one this request came to. */
    private String issuer() {
        if (StringUtils.hasText(settings.issuer())) return settings.issuer().replaceAll("/+$", "");
        return RequestContextHolder.getRequestAttributes() == null ? "" : ServletUriComponentsBuilder.fromCurrentContextPath().toUriString();
    }

    private List<String> problems(ConnectedApp app, String issuer) {
        List<String> problems = new ArrayList<>();
        if (!settings.enabled()) problems.add("Signing in to other applications is turned off on this server (baobab.security.sso.enabled).");
        if (!Boolean.TRUE.equals(app.getEnabled())) problems.add("This app is not enabled.");
        if (!app.publicClient() && !StringUtils.hasText(app.getClientSecretHash())) problems.add("This app has no secret yet. Use New secret.");
        if (app.signOutNoticeAddress() != null && !StringUtils.hasText(settings.issuer())) {
            problems.add("Sign-out notices are sent only when baobab.security.sso.issuer is set.");
        }
        URI address = issuer.isEmpty() ? null : URI.create(issuer);
        boolean here = address != null && HERE.contains(address.getHost());
        if (!here && !StringUtils.hasText(settings.issuer())) {
            problems.add("The server does not know its public address. Set baobab.security.sso.issuer.");
        }
        if (!here && address != null && !"https".equals(address.getScheme())) problems.add("People need HTTPS to sign in safely.");
        if (app.publicClient() && !app.allowedScopes().contains(ConnectedAppService.API)) {
            problems.add("The portal SDK also needs " + ConnectedAppService.SEES.get(ConnectedAppService.API) + ", under May Use.");
        }
        if (app.publicClient() && app.allowedScopes().contains(ConnectedAppService.API)) {
            app.returnAddresses().stream().map(ConnectedAppSetup::origin).distinct()
                    .filter(origin -> origin.startsWith("http") && !issuer.equals(origin) && !issuer.startsWith(origin + "/") && !allowedOrigins.contains(origin))
                    .forEach(origin -> problems.add("Pages at " + origin + " may not call the API yet. Add it to baobab.security.allowed-origins."));
        }
        return problems;
    }

    private static String origin(String address) {
        URI uri = URI.create(address);
        return uri.getScheme() + "://" + uri.getRawAuthority();
    }

    private static Example springBoot(String issuer, String clientId, String scope) {
        return new Example("Spring Boot", "yaml", """
                # With spring-boot-starter-security-oauth2-client.
                # Return address: {your app}/login/oauth2/code/baobab
                # Turn on PKCE too, as "A Spring Boot application" in the guide shows.
                spring:
                  security:
                    oauth2:
                      client:
                        registration:
                          baobab:
                            client-id: %s
                            client-secret: ${BAOBAB_CLIENT_SECRET}
                            scope: %s
                        provider:
                          baobab:
                            issuer-uri: %s
                """.formatted(clientId, scope.replace(' ', ','), issuer));
    }

    private static Example node(String issuer, String clientId, String scope, String back) {
        return new Example("Node.js", "javascript", """
                // npm install express express-session openid-client
                import express from 'express';
                import session from 'express-session';
                import * as oidc from 'openid-client';

                const back = '%s';
                const baobab = await oidc.discovery(new URL('%s'), '%s', process.env.BAOBAB_CLIENT_SECRET%s);

                const app = express();
                app.use(session({ secret: process.env.SESSION_SECRET, resave: false, saveUninitialized: false, cookie: { sameSite: 'lax' } }));

                app.get('/login', async (req, res) => {
                  const verifier = oidc.randomPKCECodeVerifier();
                  const state = oidc.randomState();
                  req.session.signIn = { verifier, state };
                  res.redirect(oidc.buildAuthorizationUrl(baobab, {
                    redirect_uri: back, scope: '%s', state,
                    code_challenge: await oidc.calculatePKCECodeChallenge(verifier), code_challenge_method: 'S256'
                  }).href);
                });

                app.get(new URL(back).pathname, async (req, res) => {
                  const { verifier, state } = req.session.signIn ?? {};
                  const answer = new URL(req.url, back);
                  const tokens = await oidc.authorizationCodeGrant(baobab, answer, { pkceCodeVerifier: verifier, expectedState: state });
                  req.session.regenerate(() => {
                    req.session.user = tokens.claims(); // sub, name, email
                    res.redirect('/');
                  });
                });

                app.get('/', (req, res) => req.session.user ? res.send(`Hello ${req.session.user.sub}`) : res.redirect('/login'));
                app.listen(new URL(back).port || 3000);
                """.formatted(back, issuer, clientId, issuer.startsWith("http:")
                ? ", undefined, { execute: [oidc.allowInsecureRequests] }" : "", scope));
    }

    private static Example python(String issuer, String clientId, String scope, String back) {
        return new Example("Python (FastAPI)", "python", """
                # pip install fastapi uvicorn authlib httpx itsdangerous
                import os
                from urllib.parse import urlparse
                from authlib.integrations.starlette_client import OAuth
                from fastapi import FastAPI, Request
                from fastapi.responses import RedirectResponse
                from starlette.middleware.sessions import SessionMiddleware

                BACK = "%s"
                app = FastAPI()
                app.add_middleware(SessionMiddleware, secret_key=os.environ["SESSION_SECRET"], same_site="lax")

                oauth = OAuth()
                oauth.register(
                    "baobab",
                    server_metadata_url="%s/.well-known/openid-configuration",
                    client_id="%s",
                    client_secret=os.environ["BAOBAB_CLIENT_SECRET"],
                    client_kwargs={"scope": "%s", "code_challenge_method": "S256"},
                )

                @app.get("/login")
                async def login(request: Request):
                    return await oauth.baobab.authorize_redirect(request, BACK)

                @app.get(urlparse(BACK).path)
                async def callback(request: Request):
                    tokens = await oauth.baobab.authorize_access_token(request)  # checks state, PKCE and the ID token
                    request.session.clear()
                    request.session["user"] = dict(tokens["userinfo"])  # sub, name, email
                    return RedirectResponse("/")

                @app.get("/")
                async def home(request: Request):
                    user = request.session.get("user")
                    return {"hello": user["sub"]} if user else RedirectResponse("/login")

                # Run: uvicorn main:app --port %s
                """.formatted(back, issuer, clientId, scope, portOf(back)));
    }

    private static String portOf(String address) {
        int port = java.net.URI.create(address).getPort();
        return port > 0 ? String.valueOf(port) : "8000";
    }

    private static Example portal(String issuer, String clientId) {
        return new Example("Portal or single-page app", "typescript", """
                import { BaobabApi } from '@baobab/web';

                const api = new BaobabApi('%s', '%s');

                // When the page opens: the user, if they just signed in.
                const user = await api.finishSignIn();

                // From the button.
                await api.signInWithBaobab({ clientId: '%s' });
                """.formatted(ConnectedAppService.workspaceOf(clientId), issuer, clientId));
    }

    private static Example values(String issuer, ConnectedApp app, String scope, String back) {
        return new Example("Any other application", "properties", """
                # OpenID Connect, authorization code flow with PKCE (S256)
                issuer=%s
                discovery=%s/.well-known/openid-configuration
                client_id=%s
                %sredirect_uri=%s
                scope=%s
                """.formatted(issuer, issuer, app.getClientId(), app.publicClient() ? "" : "client_secret=\n", back, scope));
    }
}
