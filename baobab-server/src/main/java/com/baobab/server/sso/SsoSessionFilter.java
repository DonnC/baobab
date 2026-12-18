package com.baobab.server.sso;

import com.baobab.core.document.ConnectedApp;
import com.baobab.core.security.BaobabAuthenticatedUser;
import com.baobab.server.auth.BaobabSessionProperties;
import com.baobab.server.auth.PasswordChanges;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.context.SecurityContextImpl;
import org.springframework.security.oauth2.core.endpoint.OAuth2ParameterNames;
import org.springframework.security.web.savedrequest.RequestCache;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;

/**
 * Decides whether the browser's session may sign in to the application that asks: still valid, in the application's
 * workspace, with a password that need not be changed and the role the application wants.
 */
@RequiredArgsConstructor
class SsoSessionFilter extends OncePerRequestFilter {

    static final String AUTHORIZE = "/oauth2/authorize", PASSWORD = "/sso/password";

    private final ConnectedAppService apps;
    private final SsoPeople people;
    private final BaobabSessionProperties sessions;
    private final RequestCache requests;
    private final SsoPageWriter pages;

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        Authentication current = SecurityContextHolder.getContext().getAuthentication();
        HttpSession session = request.getSession(false);
        if (session == null || current == null || !(current.getPrincipal() instanceof BaobabAuthenticatedUser user)) {
            chain.doFilter(request, response);
            return;
        }
        boolean tooOld = session.getCreationTime() + sessions.maxLifetime().toMillis() <= System.currentTimeMillis();
        if (tooOld || people.current(user).isEmpty()) {
            session.invalidate();
            asNobody(request, response, chain);
            return;
        }
        String path = request.getRequestURI().substring(request.getContextPath().length());
        String clientId = request.getParameter(OAuth2ParameterNames.CLIENT_ID);
        String workspace = ConnectedAppService.workspaceOf(clientId);
        if (workspace != null && !workspace.equals(user.tenantId())) {
            asNobody(request, response, chain);
            return;
        }
        boolean asksForApp = path.equals(AUTHORIZE) || path.equals("/sso/consent");
        if (asksForApp && PasswordChanges.required(user)) {
            requests.saveRequest(request, response);
            response.sendRedirect(request.getContextPath() + PASSWORD);
            return;
        }
        ConnectedApp app = asksForApp ? apps.byClientId(clientId).orElse(null) : null;
        if (app != null && Boolean.TRUE.equals(app.getEnabled()) && people.current(user, app).isEmpty()) {
            pages.message(request, response, user.tenantId(), app, 403,
                    "No access", "Your account may not use " + app.getAppName() + ". Ask your administrator.");
            return;
        }
        // Only for this request: the session keeps the one from sign-in.
        SecurityContextHolder.setContext(new SecurityContextImpl(people.storable(current)));
        chain.doFilter(request, response);
    }

    private static void asNobody(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        SecurityContextHolder.setContext(new SecurityContextImpl());
        chain.doFilter(request, response);
    }
}
