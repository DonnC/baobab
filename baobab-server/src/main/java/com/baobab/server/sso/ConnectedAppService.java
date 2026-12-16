package com.baobab.server.sso;

import com.baobab.core.document.ConnectedApp;
import com.baobab.core.exception.BaobabNotFoundException;
import com.baobab.core.exception.BaobabValidationException;
import com.baobab.core.metadata.BResourceRegistry;
import com.baobab.core.persistence.BaobabDB;
import com.baobab.core.persistence.FilterCriterion;
import com.baobab.core.persistence.SqlFilterOperator;
import com.baobab.core.security.BaobabApiKeys;
import com.baobab.core.security.BaobabConnectedApps;
import com.baobab.core.security.TenantContext;
import com.baobab.core.service.DocumentService;
import com.baobab.core.utils.BaobabConstants;
import com.baobab.server.branding.BrandingService;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.net.URI;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/** Connected Apps: where they may send people back to, and their secrets. */
@Service
public class ConnectedAppService extends DocumentService<ConnectedApp> implements BaobabConnectedApps {

    /** What an app may ask for; {@link #API} lets it use Baobab's API as the person. */
    public static final String PROFILE = "profile", EMAIL = "email", ROLES = "roles", API = "api";
    /** The same words as the form's May See. */
    static final Map<String, String> SEES = Map.of(PROFILE, "Name", EMAIL, "Email address", ROLES, "Roles",
            API, "Everything the person can, through the API");
    private static final Set<String> SCOPES = SEES.keySet();
    private static final Set<String> LOOPBACK = Set.of("localhost", "127.0.0.1", "[::1]");

    private final BrandingService branding;
    private final PasswordEncoder passwords;
    private final SsoProperties settings;
    private final ConnectedAppSetup setup;
    private final ObjectProvider<AppSignIns> signIns;

    public ConnectedAppService(BaobabDB db, BResourceRegistry registry, BrandingService branding, PasswordEncoder passwords,
            SsoProperties settings, ConnectedAppSetup setup, ObjectProvider<AppSignIns> signIns) {
        super(db, registry, ConnectedApp.class);
        this.branding = branding;
        this.passwords = passwords;
        this.settings = settings;
        this.setup = setup;
        this.signIns = signIns;
    }

    /** Switching an app off works at once, on every server. */
    @Override
    protected boolean cachesDocuments() {
        return false;
    }

    @Override
    protected void beforeValidate(ConnectedApp app) {
        if (app.getClientId() == null || app.getClientId().isBlank()) {
            // The workspace is part of the id, so an application needs no other setting to name it.
            app.setClientId(TenantContext.requireTenantId() + "." + BaobabApiKeys.newKey());
        }
        if (app.getEnabled() == null) app.setEnabled(true);
        if (app.getAskConsent() == null) app.setAskConsent(true);
        if (app.getAppType() == null || app.getAppType().isBlank()) app.setAppType(ConnectedApp.SERVER);
    }

    @Override
    protected void validate(ConnectedApp app) {
        if (app.getAppName() == null || app.getAppName().isBlank()) {
            throw new BaobabValidationException("Name is required.");
        }
        if (!Set.of(ConnectedApp.SERVER, ConnectedApp.BROWSER).contains(app.getAppType())) {
            throw new BaobabValidationException("Type must be " + ConnectedApp.SERVER + " or " + ConnectedApp.BROWSER + ".");
        }
        if (app.returnAddresses().isEmpty()) {
            throw new BaobabValidationException("Return Addresses needs at least one address.");
        }
        app.returnAddresses().forEach(address -> checkAddress(address, app.publicClient()));
        app.signOutAddresses().forEach(address -> checkAddress(address, app.publicClient()));
        for (String scope : app.allowedScopes()) {
            if (!SCOPES.contains(scope)) {
                throw new BaobabValidationException("An application cannot see \"" + scope + "\".");
            }
        }
        if (app.publicClient()) {
            app.setClientSecretHash(null);
        }
        branding.image(app.getLogo(), "Logo");
    }

    @Override
    protected void afterDelete(ConnectedApp app) {
        signIns.ifAvailable(known -> known.forget(app.getClientId()));
    }

    /** An enabled or disabled app by its client id, in whichever workspace the id names. */
    public Optional<ConnectedApp> byClientId(String clientId) {
        String workspace = workspaceOf(clientId);
        return workspace == null ? Optional.empty() : TenantContext.callAs(TenantContext.system(workspace), () ->
                getList(BaobabConstants.Resources.CONNECTED_APP,
                        List.of(new FilterCriterion("client_id", SqlFilterOperator.EQ, clientId)), 1, 0).stream().findFirst());
    }

    /** The workspace a client id belongs to, or null when it is not one. */
    public static String workspaceOf(String clientId) {
        int end = clientId == null ? -1 : clientId.lastIndexOf('.');
        return end <= 0 ? null : clientId.substring(0, end);
    }

    /** Why an app was refused for what it asked to see, for whoever can change it. */
    String missingScopes(String clientId, String asked) {
        List<String> allowed = byClientId(clientId).map(ConnectedApp::allowedScopes).orElse(List.of());
        String missing = java.util.Arrays.stream(asked == null ? new String[0] : asked.trim().split("\\s+"))
                .filter(scope -> !scope.equals("openid") && !allowed.contains(scope))
                .map(scope -> SEES.getOrDefault(scope, scope)).distinct().collect(java.util.stream.Collectors.joining("; "));
        return "This application needs more under May See in Connected Apps: " + missing + ". An administrator can tick it.";
    }

    @Override
    public boolean enabled() {
        return settings.enabled();
    }

    @Override
    @Transactional
    public String newSecret(String name) {
        ConnectedApp app = required(name);
        if (app.publicClient()) {
            throw new BaobabValidationException("A browser or mobile app cannot keep a secret.");
        }
        String secret = BaobabApiKeys.newSecret();
        app.setClientSecretHash(passwords.encode(secret));
        save(app);
        return secret;
    }

    @Override
    public AppSetup setup(String name) {
        return setup.of(required(name));
    }

    @Override
    public void withdraw(String name, String username) {
        ConnectedApp app = required(name);
        signIns.ifAvailable(known -> known.withdraw(app, username));
    }

    private ConnectedApp required(String name) {
        return getDocument(BaobabConstants.Resources.CONNECTED_APP, name)
                .orElseThrow(() -> new BaobabNotFoundException(BaobabConstants.Resources.CONNECTED_APP, name));
    }

    /** A code sent to the wrong address signs a stranger in, so only exact, encrypted or local ones are accepted. */
    private static void checkAddress(String address, boolean mobile) {
        URI uri;
        try {
            uri = new URI(address);
        } catch (java.net.URISyntaxException malformed) {
            throw new BaobabValidationException(address + " is not a web address.");
        }
        String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
        boolean web = uri.getHost() != null && (scheme.equals("https")
                || (scheme.equals("http") && LOOPBACK.contains(uri.getHost().toLowerCase(Locale.ROOT))));
        // A mobile app's own scheme is a reversed domain name it controls, such as com.example.app:/signed-in.
        boolean ownScheme = mobile && scheme.contains(".");
        if (!web && !ownScheme) {
            throw new BaobabValidationException(address + " must start with https://.");
        }
        if (address.contains("*") || uri.getRawFragment() != null || uri.getRawUserInfo() != null) {
            throw new BaobabValidationException(address + " must be one exact address, without *, # or a user name.");
        }
    }
}
