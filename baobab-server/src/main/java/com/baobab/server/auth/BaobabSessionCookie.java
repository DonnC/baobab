package com.baobab.server.auth;

import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.ResponseCookie;

import java.time.Duration;
import java.util.Optional;
import java.util.Set;

/**
 * The browser session cookie set at sign-in, so Desk survives a reload without scripts ever holding
 * the token: HttpOnly, SameSite=Strict, Secure on HTTPS. API clients keep using the Bearer token.
 */
public final class BaobabSessionCookie {

    public static final String NAME = "baobab_session";
    private static final Set<String> SAFE_METHODS = Set.of("GET", "HEAD", "OPTIONS");

    private BaobabSessionCookie() {
    }

    public static String issue(HttpServletRequest request, String token, Duration maxAge) {
        return build(request, token, maxAge).toString();
    }

    public static String clear(HttpServletRequest request) {
        return build(request, "", Duration.ZERO).toString();
    }

    public static Optional<String> read(HttpServletRequest request) {
        Cookie[] cookies = request.getCookies();
        if (cookies == null) {
            return Optional.empty();
        }
        for (Cookie cookie : cookies) {
            if (NAME.equals(cookie.getName()) && cookie.getValue() != null && !cookie.getValue().isBlank()) {
                return Optional.of(cookie.getValue());
            }
        }
        return Optional.empty();
    }

    /**
     * A cookie travels with any request the browser makes, so a state-changing request must also carry
     * a header a cross-site form cannot set, and come from this origin when the browser says where from.
     */
    public static boolean allowsCookieAuthentication(HttpServletRequest request, String requiredHeader) {
        if (SAFE_METHODS.contains(request.getMethod())) {
            return true;
        }
        String header = request.getHeader(requiredHeader);
        if (header == null || header.isBlank()) {
            return false;
        }
        // Browsers state where a request came from, and proxies leave it alone, unlike Host.
        String fetchSite = request.getHeader("Sec-Fetch-Site");
        if (fetchSite != null && !fetchSite.isBlank()) {
            return !"cross-site".equalsIgnoreCase(fetchSite);
        }
        String origin = request.getHeader("Origin");
        if (origin == null || origin.isBlank()) {
            return true;
        }
        try {
            java.net.URI uri = java.net.URI.create(origin);
            String originHost = uri.getPort() < 0 ? uri.getHost() : uri.getHost() + ":" + uri.getPort();
            return originHost.equalsIgnoreCase(request.getHeader("Host"))
                    || originHost.equalsIgnoreCase(request.getHeader("X-Forwarded-Host"));
        } catch (IllegalArgumentException exception) {
            return false;
        }
    }

    private static ResponseCookie build(HttpServletRequest request, String value, Duration maxAge) {
        String path = request.getContextPath() == null || request.getContextPath().isEmpty() ? "/" : request.getContextPath();
        return ResponseCookie.from(NAME, value)
                .httpOnly(true)
                .secure(request.isSecure())
                .sameSite("Strict")
                .path(path)
                .maxAge(maxAge)
                .build();
    }
}
