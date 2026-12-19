package com.baobab.server.auth;

import com.baobab.core.utils.BaobabConstants;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpHeaders;
import org.springframework.session.web.http.CookieHttpSessionIdResolver;
import org.springframework.session.web.http.DefaultCookieSerializer;
import org.springframework.session.web.http.HttpSessionIdResolver;

import java.time.Duration;
import java.util.List;
import java.util.regex.Pattern;

/**
 * Finds a session by the browser's cookie or by the token sign-in returned, sent as a Bearer token. A request with
 * credentials of its own never uses the cookie.
 */
public class BaobabSessionIdResolver implements HttpSessionIdResolver {

    public static final String COOKIE = "baobab_session";
    private static final String BEARER = "Bearer ";
    private static final Pattern SESSION_ID =
            Pattern.compile("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}");

    private final CookieHttpSessionIdResolver cookies = new CookieHttpSessionIdResolver();

    public BaobabSessionIdResolver(Duration maxLifetime) {
        DefaultCookieSerializer serializer = new DefaultCookieSerializer();
        serializer.setCookieName(COOKIE);
        serializer.setUseHttpOnlyCookie(true);
        // Strict would drop the cookie when another application sends someone here to sign in.
        serializer.setSameSite("Lax");
        serializer.setCookieMaxAge(Math.toIntExact(maxLifetime.toSeconds()));
        cookies.setCookieSerializer(serializer);
    }

    /** Whether the request brings credentials of its own: a token, or a machine client's id and secret. */
    public static boolean hasCredentials(HttpServletRequest request) {
        return request.getHeader(HttpHeaders.AUTHORIZATION) != null
                || request.getHeader(BaobabConstants.HEADER_CLIENT_ID) != null
                || request.getHeader(BaobabConstants.HEADER_CLIENT_SECRET) != null;
    }

    @Override
    public List<String> resolveSessionIds(HttpServletRequest request) {
        if (!hasCredentials(request)) {
            return cookies.resolveSessionIds(request);
        }
        String authorization = request.getHeader(HttpHeaders.AUTHORIZATION);
        if (authorization != null && authorization.startsWith(BEARER)
                && SESSION_ID.matcher(authorization.substring(BEARER.length())).matches()) {
            return List.of(authorization.substring(BEARER.length()));
        }
        return List.of();
    }

    @Override
    public void setSessionId(HttpServletRequest request, HttpServletResponse response, String sessionId) {
        cookies.setSessionId(request, response, sessionId);
    }

    @Override
    public void expireSession(HttpServletRequest request, HttpServletResponse response) {
        cookies.expireSession(request, response);
    }
}
