package com.baobab.server.config;

import com.baobab.core.settings.BaobabSettingsProvider;
import com.baobab.server.auth.BaobabSignIn;
import com.baobab.core.exception.BaobabErrors;
import com.baobab.core.exception.ErrorCode;
import com.baobab.core.audit.AuditActorKind;
import com.baobab.core.audit.AuditExecutionContext;
import com.baobab.core.context.BaobabExecution;
import com.baobab.core.context.BaobabLocal;
import com.baobab.core.security.BaobabAuthenticatedUser;
import com.baobab.core.security.BaobabSecurityService;
import com.baobab.core.security.BaobabSecuritySnapshot;
import com.baobab.core.security.TenantExecution;
import com.baobab.core.utils.BaobabConstants;
import com.baobab.server.api.BaobabProblem;
import com.baobab.server.audit.AuditRequestFilter;
import com.baobab.server.auth.BaobabRequestTenant;
import com.baobab.server.auth.BaobabSessionIdResolver;
import com.baobab.server.auth.LocalBaobabCredentials;
import com.baobab.server.auth.MachineClient;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Locale;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.context.SecurityContextImpl;
import org.springframework.security.web.util.matcher.RequestMatcher;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.util.UriUtils;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Set;

/**
 * Runs the rest of a request as the person Spring Security found: their workspace, roles and permissions as they are
 * now, not as they were at sign-in. Disabling someone therefore ends their sessions with the next request.
 */
class BaobabRequestContextFilter extends OncePerRequestFilter {

    /** All a session may call while its password must be changed. */
    private static final Set<String> PASSWORD_CHANGE_ALLOWED =
            Set.of("/api/auth/password", "/api/auth/me", "/api/auth/logout", "/api/branding");

    private final BaobabSecurityService security;
    private final ObjectMapper mapper;
    private final Duration maxSessionLifetime;
    private final boolean developmentActorEnabled;
    /** Where people sign in or up. Whoever is signed in already does not matter there. */
    private final RequestMatcher signInRequests;
    /** Desk's and the portals' own files, which need no sign-in: the page that changes the password is one of them. */
    private final RequestMatcher publicPages;
    private final RequestMatcher skipped;
    private final BaobabSettingsProvider settings;

    BaobabRequestContextFilter(BaobabSecurityService security, ObjectMapper mapper, Duration maxSessionLifetime,
            boolean developmentActorEnabled, RequestMatcher signInRequests, RequestMatcher publicPages, RequestMatcher skipped) {
        this(security, mapper, maxSessionLifetime, developmentActorEnabled, signInRequests, publicPages, skipped, null);
    }

    /**
     * With {@code settings}, a workspace's System Settings may shorten sessions: how long one lasts without use and
     * how long it lasts at most. They never lengthen them past the server's own limits.
     */
    BaobabRequestContextFilter(BaobabSecurityService security, ObjectMapper mapper, Duration maxSessionLifetime,
            boolean developmentActorEnabled, RequestMatcher signInRequests, RequestMatcher publicPages, RequestMatcher skipped,
            BaobabSettingsProvider settings) {
        this.settings = settings;
        this.security = security;
        this.mapper = mapper;
        this.maxSessionLifetime = maxSessionLifetime;
        this.developmentActorEnabled = developmentActorEnabled;
        this.signInRequests = signInRequests;
        this.publicPages = publicPages;
        this.skipped = skipped;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return skipped.matches(request);
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        Authentication current = signInRequests.matches(request) ? null
                : SecurityContextHolder.getContext().getAuthentication();
        if (current != null && current.getPrincipal() instanceof BaobabAuthenticatedUser user) {
            asUser(user, current, request, response, chain);
        } else if (current != null && current.getPrincipal() instanceof MachineClient client) {
            run(client.name(), client.tenant(), client.snapshot(), AuditActorKind.MACHINE, current, request, response, chain);
        } else if (developmentActorEnabled && !signInRequests.matches(request)) {
            // Acting as anyone by header is for this machine only: a page on another site that renames itself to a
            // local address (DNS rebinding) still sends its own Host, which is refused here.
            if (!loopbackHost(request.getServerName())) {
                response.sendError(HttpServletResponse.SC_FORBIDDEN, "Development sign-in only answers on localhost.");
                return;
            }
            String tenant = BaobabRequestTenant.of(request);
            String named = request.getHeader(BaobabConstants.HEADER_ACTOR);
            String actor = named == null || named.isBlank() ? BaobabConstants.DEFAULT_ACTOR : named;
            run(actor, tenant, security.resolveSnapshot(tenant, actor, false), AuditActorKind.DEVELOPMENT, null,
                    request, response, chain);
        } else {
            anonymously(request, response, chain);
        }
    }

    private void asUser(BaobabAuthenticatedUser user, Authentication current, HttpServletRequest request,
            HttpServletResponse response, FilterChain chain) throws ServletException, IOException {
        HttpSession session = request.getSession(false);
        String named = BaobabRequestTenant.named(request);
        Duration lifetime = maxSessionLifetime;
        if (session != null && settings != null) {
            var chosen = settings.of(user.tenantId()).security();
            if (chosen.sessionLifetime().compareTo(lifetime) < 0) lifetime = chosen.sessionLifetime();
            // How long it may sit unused, from this request on; the server's own idle time stays the longest.
            int idle = (int) Math.min(Integer.MAX_VALUE, chosen.idleTimeout().toSeconds());
            if (idle > 0 && (session.getMaxInactiveInterval() <= 0 || idle < session.getMaxInactiveInterval())) session.setMaxInactiveInterval(idle);
        }
        boolean expired = session != null && session.getCreationTime() + lifetime.toMillis() <= Instant.now().toEpochMilli();
        BaobabSecuritySnapshot snapshot = expired ? null : security.resolveAuthenticatedUserSnapshot(user);
        boolean active = !expired && BaobabSecurityService.isActiveUser(snapshot)
                && (session == null || security.isInteractiveLoginEnabled(user));
        if (!active && session != null) {
            session.invalidate();
        }
        if (!active || (named != null && !named.equals(user.tenantId()))) {
            if (BaobabSessionIdResolver.hasCredentials(request)) {
                refuse(request, response, HttpStatus.UNAUTHORIZED, "Invalid or expired session", BaobabErrors.SIGNED_OUT);
            } else {
                // The browser sends its cookie with everything; public pages still load.
                anonymously(request, response, chain);
            }
            return;
        }
        if (session != null && Boolean.TRUE.equals(user.metadata().get(LocalBaobabCredentials.PASSWORD_CHANGE_REQUIRED))
                && !PASSWORD_CHANGE_ALLOWED.contains(path(request)) && !publicPages.matches(request)) {
            refuse(request, response, HttpStatus.FORBIDDEN, "Choose a new password to continue.", BaobabErrors.NEW_PASSWORD);
            return;
        }
        if (session != null && session.getAttribute(BaobabSignIn.ACTIVITY_SESSION) instanceof String marker) {
            AuditExecutionContext.current().ifPresent(state -> state.session = marker);
        }
        // A call with a Connected App's token: the audit names the app, and a Server app acting as itself is a machine.
        user.connectedApp().ifPresent(app -> AuditExecutionContext.current().ifPresent(state -> state.connectedApp = app));
        // A token with Read-only API reads; anything that could change something is refused before it starts.
        if (user.isReadOnlyToken() && !READ_METHODS.contains(request.getMethod())) {
            refuse(request, response, HttpStatus.FORBIDDEN,
                    "This application may only read: its token has Read-only API, so it cannot " + request.getMethod() + " here.", BaobabErrors.NOT_ALLOWED);
            return;
        }
        BaobabAuthenticatedUser withCurrentRoles = new BaobabAuthenticatedUser(user.id(), user.username(), user.email(),
                user.displayName(), user.tenantId(), Set.copyOf(snapshot.roles()), user.metadata());
        // A Connected App limited to some documents reaches only those, whatever else the person may do.
        BaobabSecuritySnapshot allowed = user.connectedAppDocuments().map(snapshot::limitedTo).orElse(snapshot);
        run(user.username(), user.tenantId(), allowed, user.isServiceCall() ? AuditActorKind.MACHINE : AuditActorKind.USER,
                new UsernamePasswordAuthenticationToken(withCurrentRoles, null, current.getAuthorities()), request, response, chain);
    }

    private void run(String actor, String tenant, BaobabSecuritySnapshot snapshot, AuditActorKind kind,
            Authentication current, HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        AuditExecutionContext.identity(tenant, actor, kind);
        List<String> roles = snapshot.roles();
        BaobabExecution execution = BaobabExecution.current()
                .withTenant(new TenantExecution(tenant, actor, Set.copyOf(roles), false))
                .withUser(BaobabLocal.Context.builder()
                        .userName(snapshot.currentUser().displayName())
                        .userEmail(snapshot.currentUser().email())
                        .tenantId(tenant)
                        .roles(roles)
                        .build())
                .withPermissions(snapshot);
        Object principal = kind == AuditActorKind.USER || current != null && current.getPrincipal() instanceof BaobabAuthenticatedUser
                ? current.getPrincipal() : actor;
        var authorities = new ArrayList<GrantedAuthority>(
                current == null ? List.of() : current.getAuthorities());
        roles.stream().map(SimpleGrantedAuthority::new).forEach(authorities::add);
        // A new context: the session keeps the one from sign-in.
        SecurityContextHolder.setContext(new SecurityContextImpl(
                new UsernamePasswordAuthenticationToken(principal, null, authorities)));
        AuditRequestFilter.within(execution, request, response, chain);
    }

    private static void anonymously(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        Authentication current = SecurityContextHolder.getContext().getAuthentication();
        if (current != null && !(current instanceof AnonymousAuthenticationToken)) {
            SecurityContextHolder.setContext(new SecurityContextImpl());
        }
        AuditRequestFilter.within(BaobabExecution.current().withTenant(
                new TenantExecution(BaobabRequestTenant.of(request), "anonymous", Set.of(), false)), request, response, chain);
    }

    private static final Set<String> READ_METHODS = Set.of("GET", "HEAD", "OPTIONS");

    private void refuse(HttpServletRequest request, HttpServletResponse response, HttpStatus status, String detail, ErrorCode code)
            throws IOException {
        BaobabProblem.write(mapper, request, response, status, detail, code);
    }

    /**
     * The path as the router sees it: percent-decoded, with ";…" parameters dropped and repeated slashes joined, so
     * a check on "/api/auth/login" cannot be dodged by writing it as "/api/auth/%6Cogin" or "/api//auth/login;x".
     */
    static String path(HttpServletRequest request) {
        String raw = request.getRequestURI().substring(request.getContextPath().length());
        String decoded;
        try { decoded = UriUtils.decode(raw, StandardCharsets.UTF_8); }
        catch (IllegalArgumentException malformed) { decoded = raw; }
        return decoded.replaceAll(";[^/]*", "").replaceAll("/{2,}", "/");
    }

    private static boolean loopbackHost(String host) {
        if (host == null) return false;
        String name = host.trim().toLowerCase(Locale.ROOT);
        if (name.startsWith("[") && name.endsWith("]")) name = name.substring(1, name.length() - 1);
        return name.equals("localhost") || name.equals("::1") || name.equals("0:0:0:0:0:0:0:1") || name.matches("127(\\.\\d{1,3}){3}");
    }
}
