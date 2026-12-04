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

    private final PortalRegistry registry;

    public PortalCacheFilter(PortalRegistry registry) {
        this.registry = registry;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return !registry.matches(request);
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        response.setHeader(HttpHeaders.CACHE_CONTROL, cacheControl(request.getRequestURI()));
        chain.doFilter(request, response);
    }

    static String cacheControl(String path) {
        return HASHED.matcher(path).find() ? IMMUTABLE : REVALIDATE;
    }
}
