package com.baobab.server.portal;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpHeaders;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.regex.Pattern;

/**
 * Caching for portal files. Build tools put a content hash in asset names, so a new build gets new
 * names: those files are cached for a year and never re-checked. Everything else, the entry
 * {@code index.html} above all, is re-checked on every visit so a redeployed portal shows at once.
 */
public class PortalCacheFilter extends OncePerRequestFilter {

    /** A name segment of 8+ letters and digits, at least one a digit, before the extension: main-6MLDFMPZ.js. */
    private static final Pattern HASHED = Pattern.compile(
            "[.-](?=[A-Za-z0-9_]*\\d)[A-Za-z0-9_]{8,}\\.(?:js|mjs|css|woff2?|ttf|otf|png|jpe?g|gif|svg|webp|avif|ico)$");
    static final String IMMUTABLE = "public, max-age=31536000, immutable";
    static final String REVALIDATE = "no-cache";

    /**
     * What Desk's pages may load and run: its own files, and data only from this server, so an injected script tag
     * or inline script does not run and a page cannot send what it reads to another server. Form scripts run through
     * {@code new Function}, hence {@code 'unsafe-eval'}; Angular sets inline styles; Desk's fonts come from Google Fonts. Images load only from this server, so injected HTML cannot send data out through an image link. Override it with
     * {@code baobab.security.desk-content-security-policy}, for example to let form scripts call another API.
     */
    static final String DESK_POLICY = "default-src 'self'; script-src 'self' 'unsafe-eval'; style-src 'self' 'unsafe-inline' https://fonts.googleapis.com; "
            + "img-src 'self' data: blob:; font-src 'self' data: https://fonts.gstatic.com; connect-src 'self' ws: wss:; worker-src 'self' blob:; "
            + "frame-src 'self'; frame-ancestors 'self'; object-src 'none'; base-uri 'self'; form-action 'self'";

    private final PortalRegistry registry;
    private final String deskPolicy;

    public PortalCacheFilter(PortalRegistry registry) {
        this(registry, DESK_POLICY);
    }

    public PortalCacheFilter(PortalRegistry registry, String deskPolicy) {
        this.registry = registry;
        this.deskPolicy = deskPolicy;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return !registry.matches(request);
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        response.setHeader(HttpHeaders.CACHE_CONTROL, cacheControl(request.getRequestURI()));
        String path = request.getRequestURI().substring(request.getContextPath().length());
        if (!deskPolicy.isBlank() && (path.equals(PortalRegistry.DESK_PREFIX) || path.startsWith(PortalRegistry.DESK_PREFIX + "/")))
            response.setHeader("Content-Security-Policy", deskPolicy);
        chain.doFilter(request, response);
    }

    static String cacheControl(String path) {
        return HASHED.matcher(path).find() ? IMMUTABLE : REVALIDATE;
    }
}
