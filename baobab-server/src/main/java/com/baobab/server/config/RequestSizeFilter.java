package com.baobab.server.config;

import com.baobab.core.utils.BaobabConstants;
import com.baobab.server.auth.BaobabSessionIdResolver;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ReadListener;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletInputStream;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import jakarta.servlet.http.HttpServletResponse;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.Locale;

/**
 * Caps request bodies before anything reads them: {@code baobab.security.max-sign-in-request-bytes} (64 KB) for
 * sign-in and any request that carries no credentials, such as an app's guest form, {@code baobab.security.max-request-bytes} (10 MB) for the rest.
 * Uploads keep their own multipart limit. A body without a length is counted as it is read.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 5)
public class RequestSizeFilter extends OncePerRequestFilter {
    private final long signInLimit;
    private final long limit;

    public RequestSizeFilter(@Value("${baobab.security.max-sign-in-request-bytes:65536}") long signInLimit,
                             @Value("${baobab.security.max-request-bytes:10485760}") long limit) {
        this.signInLimit = signInLimit;
        this.limit = limit;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String type = request.getContentType() == null ? "" : request.getContentType().toLowerCase(Locale.ROOT);
        if (type.startsWith("multipart/")) { chain.doFilter(request, response); return; }
        String path = BaobabRequestContextFilter.path(request);
        long cap = path.startsWith("/api/auth/") || path.startsWith("/sso/") || path.startsWith("/oauth2/") || !credentialed(request)
                ? signInLimit : limit;
        long declared = request.getContentLengthLong();
        if (declared > cap) { tooLarge(response, cap); return; }
        try {
            chain.doFilter(declared >= 0 ? request : new Counted(request, cap), response);
        } catch (TooLarge stopped) {
            if (!response.isCommitted()) tooLarge(response, cap);
        }
    }

    /** A token, an API key or a session cookie; whether it is valid is checked later. */
    private static boolean credentialed(HttpServletRequest request) {
        if (BaobabSessionIdResolver.hasCredentials(request)
                || request.getHeader(BaobabConstants.HEADER_ACTOR) != null) return true;
        Cookie[] cookies = request.getCookies();
        if (cookies == null) return false;
        for (Cookie cookie : cookies) {
            if (BaobabSessionIdResolver.COOKIE.equals(cookie.getName())) return true;
        }
        return false;
    }

    private static void tooLarge(HttpServletResponse response, long cap) throws IOException {
        response.setStatus(413);
        response.setContentType("application/json");
        response.getWriter().write("{\"status\":413,\"message\":\"The request is larger than " + (cap / 1024) + " KB.\"}");
    }

    static final class TooLarge extends IOException {
        TooLarge() { super("Request body too large"); }
    }

    /** Counts a body sent without a length and stops it at the cap. */
    private static final class Counted extends HttpServletRequestWrapper {
        private final long cap;
        private ServletInputStream stream;

        Counted(HttpServletRequest request, long cap) { super(request); this.cap = cap; }

        @Override
        public ServletInputStream getInputStream() throws IOException {
            if (stream != null) return stream;
            ServletInputStream body = super.getInputStream();
            stream = new ServletInputStream() {
                private long read;
                private void count(long n) throws TooLarge { if (n > 0 && (read += n) > cap) throw new TooLarge(); }
                @Override public int read() throws IOException { int b = body.read(); if (b >= 0) count(1); return b; }
                @Override public int read(byte[] buffer, int offset, int length) throws IOException {
                    int n = body.read(buffer, offset, length); count(n); return n;
                }
                @Override public boolean isFinished() { return body.isFinished(); }
                @Override public boolean isReady() { return body.isReady(); }
                @Override public void setReadListener(ReadListener listener) { body.setReadListener(listener); }
            };
            return stream;
        }

        @Override
        public BufferedReader getReader() throws IOException {
            return new BufferedReader(new InputStreamReader(getInputStream(),
                    getCharacterEncoding() == null ? "UTF-8" : getCharacterEncoding()));
        }
    }
}
