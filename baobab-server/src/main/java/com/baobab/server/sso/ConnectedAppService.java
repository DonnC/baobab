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
import java.net.URISyntaxException;
import java.time.Instant;
import java.util.Arrays;
import java.util.Collection;
import java.util.Comparator;
import java.util.stream.Collectors;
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

    /**
     * What an app may ask for; {@link #API} lets it use Baobab's API as the person, {@link #API_READ} only to read
     * (other requests are refused).
     */
    public static final String PROFILE = "profile", EMAIL = "email", ROLES = "roles", API = "api", API_READ = "api.read";
    /** The same words as the form's May Use. */
    static final Map<String, String> SEES = Map.of(PROFILE, "Name", EMAIL, "Email address", ROLES, "Roles",
            API, "Everything the person can, through the API", API_READ, "Read what the person can see, through the API");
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

    /** The document types an administrator can limit an app to: name and label, by label, never their definitions. */
    public List<Map<String, String>> documentTypeChoices() {
        return resourceRegistry.listAll().stream()
                .map(definition -> Map.of("name", definition.resourceName(),
                        "label", definition.resourceLabel() == null ? definition.resourceName() : definition.resourceLabel()))
                .sorted(Comparator.comparing(choice -> choice.get("label")))
                .toList();
    }

    @Override
    protected void validate(ConnectedApp app) {
        if (app.getAppName() == null || app.getAppName().isBlank()) {
            throw new BaobabValidationException("Name is required.");
        }
        if (!Set.of(ConnectedApp.SERVER, ConnectedApp.BROWSER).contains(app.getAppType())) {
            throw new BaobabValidationException("Type must be " + ConnectedApp.SERVER + " or " + ConnectedApp.BROWSER + ".");
        }
        if (app.returnAddresses().isEmpty() && !serviceOnly(app)) {
            throw new BaobabValidationException("Return Addresses needs at least one address, unless the app is a Server app with Acts As set, used only by services.");
        }
        if (app.serviceUser() != null && !usesApi(app)) {
            throw new BaobabValidationException("Acts As needs API or Read-only API under May Use.");
        }
        app.returnAddresses().forEach(address -> checkAddress(address, app.publicClient()));
        app.signOutAddresses().forEach(address -> checkAddress(address, app.publicClient()));
        if (app.signOutNoticeAddress() != null) {
            if (app.publicClient()) throw new BaobabValidationException("A browser or mobile app cannot receive sign-out notices; leave Sign-out Notice Address empty.");
            checkAddress(app.signOutNoticeAddress(), false);
        }
        if (!app.documentTypes().isEmpty() && !usesApi(app)) {
            throw new BaobabValidationException("Only These Documents needs API or Read-only API under May Use.");
        }
        for (String type : app.documentTypes()) {
            if (resourceRegistry.find(type).isEmpty()) throw new BaobabValidationException("There is no document type named " + type + ".");
        }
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
        String missing = Arrays.stream(asked == null ? new String[0] : asked.trim().split("\\s+"))
                .filter(scope -> !scope.equals("openid") && !allowed.contains(scope))
                .map(scope -> SEES.getOrDefault(scope, scope)).distinct().collect(Collectors.joining("; "));
        return "This application needs more under May Use in Connected Apps: " + missing + ". An administrator can tick it.";
    }

    /** A Server app with a service user and no return address: only services use it, nobody signs in with it. */
    static boolean serviceOnly(ConnectedApp app) {
        return ConnectedApp.SERVER.equals(app.getAppType()) && app.serviceUser() != null && app.returnAddresses().isEmpty();
    }

    /** True when the app may use the API at all, fully or only to read. */
    static boolean usesApi(ConnectedApp app) {
        return app.allowedScopes().contains(API) || app.allowedScopes().contains(API_READ);
    }

    /** True when the app's own calls may only read: it has Read-only API and not API. */
    static boolean readsOnly(Collection<String> scopes) {
        return scopes.contains(API_READ) && !scopes.contains(API);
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
        // The old secret keeps working for a while, so the app's servers can change over without failed calls.
        if (app.getClientSecretHash() != null && !settings.previousSecretOverlap().isZero()) {
            app.setPreviousSecretHash(app.getClientSecretHash());
            app.setPreviousSecretUntil(Instant.now().plus(settings.previousSecretOverlap()).toString());
        }
        app.setClientSecretHash(passwords.encode(secret));
        save(app);
        return secret;
    }

    /** When the secret before the newest one stops working, or null. */
    String previousSecretUntil(String name) {
        return required(name).getPreviousSecretUntil();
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

    @Override
    public int endSignIns(String name) {
        ConnectedApp app = required(name);
        AppSignIns known = signIns.getIfAvailable();
        return known == null ? 0 : known.endAll(app);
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
        } catch (URISyntaxException malformed) {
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
