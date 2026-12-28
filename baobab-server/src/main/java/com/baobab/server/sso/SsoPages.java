package com.baobab.server.sso;

import com.baobab.core.exception.BaobabErrors;
import com.baobab.core.audit.AuditFields;
import com.baobab.core.audit.AuditOutcome;
import com.baobab.core.document.ConnectedApp;
import com.baobab.core.exception.BaobabException;
import com.baobab.core.security.BaobabAuthenticatedUser;
import com.baobab.core.security.BaobabSecrets;
import com.baobab.core.security.BaobabSignInChallenge;
import com.baobab.core.utils.BaobabConstants;
import com.baobab.server.auth.BaobabSignIn;
import com.baobab.server.auth.LoginRateLimiter;
import com.baobab.server.auth.PasswordChanges;
import com.baobab.server.auth.TooManyAttemptsException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.security.authentication.AuthenticationServiceException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.oauth2.core.endpoint.OAuth2AuthorizationRequest;
import org.springframework.security.oauth2.core.endpoint.OAuth2ParameterNames;
import org.springframework.security.oauth2.server.authorization.OAuth2Authorization;
import org.springframework.security.oauth2.server.authorization.OAuth2AuthorizationService;
import org.springframework.security.oauth2.server.authorization.OAuth2TokenType;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.security.web.savedrequest.RequestCache;
import org.springframework.security.web.savedrequest.SavedRequest;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;

import java.io.IOException;
import java.net.URI;
import java.time.Duration;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Signing in, allowing an application and taking that back, on Baobab's own pages. */
@Controller
@RequestMapping("/sso")
@ConditionalOnProperty(name = "baobab.security.sso.enabled", matchIfMissing = true)
@RequiredArgsConstructor
class SsoPages {

    private static final Duration ANSWER_TIME = Duration.ofMinutes(5);
    private static final Map<String, String> SCOPE_LABELS = Map.of(
            ConnectedAppService.PROFILE, "Your name",
            ConnectedAppService.EMAIL, "Your email address",
            ConnectedAppService.ROLES, "Your roles",
            ConnectedAppService.API, "Everything you can see and change",
            ConnectedAppService.API_READ, "Read everything you can see");

    private static final List<String> SCOPE_ORDER = List.of(ConnectedAppService.PROFILE, ConnectedAppService.EMAIL,
            ConnectedAppService.ROLES, ConnectedAppService.API, ConnectedAppService.API_READ);

    private final BaobabSignIn signIn;
    private final PasswordChanges passwords;
    private final LoginRateLimiter limits;
    private final BaobabSecrets secrets;
    private final ConnectedAppService apps;
    private final AppSignIns signIns;
    private final SsoPeople people;
    private final OAuth2AuthorizationService authorizations;
    private final SsoPageWriter pages;
    private final RequestCache requests = SsoConfiguration.pendingRequests();

    @GetMapping("/login")
    void signInPage(Authentication current, HttpServletRequest request, HttpServletResponse response) throws IOException {
        ConnectedApp app = waiting(request, response);
        BaobabAuthenticatedUser user = people.read(current);
        if (user != null && (app == null || user.tenantId().equals(ConnectedAppService.workspaceOf(app.getClientId())))) {
            goOn(request, response);
            return;
        }
        pages.write(request, response, workspace(app), app, 200, "sign-in", Map.of());
    }

    @PostMapping("/login")
    void signIn(@RequestParam(defaultValue = "") String username, @RequestParam(defaultValue = "") String password,
            @RequestParam(required = false) String kept, @RequestParam(required = false) String challenge,
            @RequestParam(defaultValue = "") String answer, HttpServletRequest request, HttpServletResponse response) throws IOException {
        ConnectedApp app = waiting(request, response);
        String tenant = workspace(app);
        Map<String, Object> form = new HashMap<>(Map.of("username", username));
        int status = 401;
        try {
            LoginRateLimiter.Decision decision = limits.address(request.getRemoteAddr());
            if (!decision.allowed()) {
                throw new TooManyAttemptsException(decision.retryAfterSeconds());
            }
            boolean answering = kept != null && challenge != null && !username.isBlank();
            String secret = answering ? secrets.redeem(kept, tenant, username, "SignIn", "password") : password;
            signIn.signIn(tenant, username, secret, answering ? Map.of(challenge, answer) : Map.of(), request, response);
            signIns.record(AuditFields.AUTH_LOGIN, app, tenant, username, AuditOutcome.COMPLETED);
            goOn(request, response);
            return;
        } catch (BaobabSignInChallenge next) {
            String secret = kept == null ? password : secrets.redeem(kept, tenant, username, "SignIn", "password");
            // The next form needs the password again. The page holds it encrypted, for this person and five minutes.
            form.put("kept", secrets.stage(secret, tenant, username, "SignIn", "password", ANSWER_TIME));
            form.put("challenge", next.challenge());
            form.put("challengeLabel", next.details().get("label") instanceof String label ? label : "Code");
            if (kept != null) form.put("error", "That code is not right.");
        } catch (TooManyAttemptsException blocked) {
            status = 429;
            response.setHeader("Retry-After", Long.toString(blocked.retryAfterSeconds()));
            form.put("error", "Too many attempts. Try again later. (" + BaobabErrors.TOO_MANY.code() + ")");
        } catch (AuthenticationServiceException unavailable) {
            status = 503;
            form.put("error", "Signing in does not work right now. Try again later. (" + BaobabErrors.SIGN_IN_DOWN.code() + ")");
        } catch (AuthenticationException | BaobabException refused) {
            signIns.record(AuditFields.AUTH_LOGIN, app, tenant, "anonymous", AuditOutcome.DENIED);
            form.put("error", "The username or password is not right. (" + BaobabErrors.WRONG_SIGN_IN.code() + ")");
        }
        pages.write(request, response, tenant, app, status, "sign-in", form);
    }

    @GetMapping("/password")
    void passwordPage(Authentication current, HttpServletRequest request, HttpServletResponse response) throws IOException {
        passwordForm(people.read(current), null, request, response);
    }

    @PostMapping("/password")
    void choosePassword(Authentication signedIn, @RequestParam String current, @RequestParam String chosen,
            @RequestParam String repeated, HttpServletRequest request, HttpServletResponse response) throws IOException {
        BaobabAuthenticatedUser user = people.read(signedIn);
        if (!chosen.equals(repeated)) {
            passwordForm(user, "The new passwords are not the same.", request, response);
            return;
        }
        // The session's own sign-in, which a full session is made from.
        SecurityContext session = (SecurityContext) request.getSession()
                .getAttribute(HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY);
        try {
            passwords.change(session.getAuthentication(), current, chosen, request, response);
        } catch (TooManyAttemptsException blocked) {
            passwordForm(user, "Too many attempts. Try again later. (" + BaobabErrors.TOO_MANY.code() + ")", request, response);
            return;
        } catch (BaobabException refused) {
            passwordForm(user, refused.getMessage(), request, response);
            return;
        }
        goOn(request, response);
    }

    @GetMapping("/consent")
    void consentPage(Authentication current, @RequestParam(name = OAuth2ParameterNames.CLIENT_ID) String clientId,
            @RequestParam(name = OAuth2ParameterNames.SCOPE, defaultValue = "") String scope,
            @RequestParam(name = OAuth2ParameterNames.STATE) String state,
            HttpServletRequest request, HttpServletResponse response) throws IOException {
        BaobabAuthenticatedUser user = people.read(current);
        ConnectedApp app = apps.byClientId(clientId).orElse(null);
        if (app == null) {
            pages.message(request, response, user.tenantId(), null, 400, "Cannot continue", "The application is not known here.");
            return;
        }
        List<Map<String, String>> scopes = labelled(Arrays.stream(scope.split(" ")).filter(app.allowedScopes()::contains).toList());
        pages.write(request, response, user.tenantId(), app, 200, "consent",
                Map.of("username", user.username(), "scopes", scopes, "state", state));
    }

    /** Signs out and starts the same request again, for someone who is signed in with the wrong account. */
    @PostMapping("/switch")
    void anotherAccount(@RequestParam String state, HttpServletRequest request, HttpServletResponse response) throws IOException {
        OAuth2Authorization asked = authorizations.findByToken(state, new OAuth2TokenType(OAuth2ParameterNames.STATE));
        OAuth2AuthorizationRequest original = asked == null ? null : asked.getAttribute(OAuth2AuthorizationRequest.class.getName());
        signIn.signOut(request);
        response.sendRedirect(request.getContextPath() + (original == null ? "/sso/login"
                : SsoSessionFilter.AUTHORIZE + "?" + URI.create(original.getAuthorizationRequestUri()).getRawQuery()));
    }

    @GetMapping("/apps")
    void appsPage(Authentication current, HttpServletRequest request, HttpServletResponse response) throws IOException {
        BaobabAuthenticatedUser user = people.read(current);
        List<Map<String, Object>> known = signIns.of(user.tenantId(), user.username()).stream().map(app -> {
            Map<String, Object> shown = pages.shown(request, user.tenantId(), app);
            shown.put("scopes", labelled(signIns.granted(app, user.username())));
            return shown;
        }).toList();
        pages.write(request, response, user.tenantId(), null, 200, "apps", Map.of("username", user.username(), "apps", known));
    }

    @PostMapping("/apps/remove")
    void removeApp(Authentication current, @RequestParam("app") String clientId, HttpServletRequest request, HttpServletResponse response)
            throws IOException {
        BaobabAuthenticatedUser user = people.read(current);
        apps.byClientId(clientId).filter(app -> user.tenantId().equals(ConnectedAppService.workspaceOf(clientId)))
                .ifPresent(app -> signIns.withdraw(app, user.username()));
        response.sendRedirect(request.getContextPath() + "/sso/apps");
    }

    @PostMapping("/logout")
    void signOut(HttpServletRequest request, HttpServletResponse response) throws IOException {
        signIn.signOut(request);
        response.sendRedirect(request.getContextPath() + "/sso/signed-out");
    }

    @GetMapping("/signed-out")
    void signedOutPage(HttpServletRequest request, HttpServletResponse response) throws IOException {
        pages.write(request, response, BaobabConstants.DEFAULT_TENANT, null, 200, "message",
                Map.of("title", "Signed out", "text", "You can close this page.", "signInAgain", true));
    }

    private void passwordForm(BaobabAuthenticatedUser user, String error, HttpServletRequest request, HttpServletResponse response)
            throws IOException {
        if (!passwords.supportedFor(user.username())) {
            pages.message(request, response, user.tenantId(), null, 200, "New password needed",
                    "Change your password where your organisation manages it, then sign in again.");
            return;
        }
        pages.write(request, response, user.tenantId(), null, error == null ? 200 : 400, "password",
                error == null ? Map.of("username", user.username()) : Map.of("username", user.username(), "error", error));
    }

    /** What people read for each scope, always in the same order. */
    private static List<Map<String, String>> labelled(Collection<String> scopes) {
        return SCOPE_ORDER.stream().filter(scopes::contains)
                .map(name -> Map.of("name", name, "label", SCOPE_LABELS.get(name))).toList();
    }

    /** The application someone was on the way to, if any. */
    private ConnectedApp waiting(HttpServletRequest request, HttpServletResponse response) {
        SavedRequest saved = requests.getRequest(request, response);
        String[] clientId = saved == null ? null : saved.getParameterValues(OAuth2ParameterNames.CLIENT_ID);
        return clientId == null || clientId.length != 1 ? null : apps.byClientId(clientId[0]).orElse(null);
    }

    private static String workspace(ConnectedApp app) {
        return app == null ? BaobabConstants.DEFAULT_TENANT : ConnectedAppService.workspaceOf(app.getClientId());
    }

    private void goOn(HttpServletRequest request, HttpServletResponse response) throws IOException {
        SavedRequest saved = requests.getRequest(request, response);
        response.sendRedirect(saved == null ? request.getContextPath() + "/sso/apps" : saved.getRedirectUrl());
    }
}
