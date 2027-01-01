package com.baobab.server.shared;

import com.baobab.core.exception.BaobabErrors;
import com.baobab.core.exception.ErrorCode;
import com.baobab.core.idempotency.BaobabIdempotencies;
import com.baobab.core.idempotency.BaobabIdempotency;
import com.baobab.core.security.TenantContext;
import com.baobab.core.utils.BaobabJsonUtils;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ReadListener;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletInputStream;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import jakarta.servlet.http.HttpServletResponse;
import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.util.ContentCachingResponseWrapper;

/**
 * {@code Idempotency-Key} on REST changes: a POST, PUT, PATCH or DELETE sent again with the same key by the same
 * person gets the first answer, with {@code Idempotency-Replayed: true}, instead of being done twice. Kept for
 * {@code baobab.api.idempotency-hours} on every server of the site. The same key with a different request is 422
 * (BB-35); a repeat while the first is still being handled is 409 (BB-36). Server failures (5xx) and answers larger
 * than the shared store keeps are not kept, so those retries run again.
 */
public class IdempotencyFilter extends OncePerRequestFilter {

    public static final String HEADER = "Idempotency-Key";
    public static final String REPLAYED = "Idempotency-Replayed";
    private static final Set<String> CHANGES = Set.of("POST", "PUT", "PATCH", "DELETE");
    private static final Pattern KEY = Pattern.compile("[\\x21-\\x7E]{1,255}");
    /** Endpoints that keep their keys themselves, for good: workflow actions answer a repeat with "Already done.". */
    private static final List<String> OWN_KEYS = List.of("/api/workflow/");

    record Answer(int status, @Nullable String contentType, @Nullable String location, String body) {
    }

    private final BaobabIdempotency once;

    public IdempotencyFilter(BaobabIdempotencies idempotencies, Duration kept) {
        this.once = idempotencies.named("baobab.api", kept);
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        String path = request.getRequestURI().substring(request.getContextPath().length());
        return request.getHeader(HEADER) == null || !CHANGES.contains(request.getMethod()) || !path.startsWith("/api/")
                || OWN_KEYS.stream().anyMatch(path::startsWith);
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String header = request.getHeader(HEADER);
        String person = TenantContext.current().filter(execution -> !execution.systemMode())
                .map(execution -> execution.userId()).orElse(null);
        if (person == null || person.isBlank()) {
            chain.doFilter(request, response);   // nobody to keep it for; sign-in and public pages are not covered
            return;
        }
        if (!KEY.matcher(header).matches()) {
            problem(response, BaobabErrors.INVALID, "An Idempotency-Key has 1 to 255 visible characters.");
            return;
        }
        boolean multipart = request.getContentType() != null && request.getContentType().toLowerCase().startsWith("multipart/");
        byte[] body = multipart ? new byte[0] : request.getInputStream().readAllBytes();
        String fingerprint = BaobabIdempotency.digest(request.getMethod() + ' ' + request.getRequestURI() + '?'
                + request.getQueryString() + '\n' + request.getContentType() + '\n'
                + (multipart ? "length " + request.getContentLengthLong() : BaobabIdempotency.digest(Base64.getEncoder().encodeToString(body))));
        String key = person + '\n' + header;
        BaobabIdempotency.Claim claim = once.claim(key, fingerprint);
        switch (claim.outcome()) {
            case DONE -> replay(response, claim.answer());
            case RUNNING -> problem(response, BaobabErrors.STILL_RUNNING, "The same request is still being handled. Wait a moment and send it again.");
            case DIFFERENT_REQUEST -> problem(response, BaobabErrors.KEY_REUSED,
                    "This Idempotency-Key was used for a different request. Use a new key for a new request.");
            case FIRST -> first(multipart ? request : new Replayable(request, body), response, chain, key, claim.token());
        }
    }

    private void first(HttpServletRequest request, HttpServletResponse response, FilterChain chain, String key, @Nullable String token)
            throws ServletException, IOException {
        ContentCachingResponseWrapper captured = new ContentCachingResponseWrapper(response);
        boolean kept = false;
        try {
            chain.doFilter(request, captured);
            if (captured.getStatus() < 500 && !request.isAsyncStarted()) {
                Answer answer = new Answer(captured.getStatus(), captured.getContentType(), captured.getHeader("Location"),
                        Base64.getEncoder().encodeToString(captured.getContentAsByteArray()));
                kept = once.complete(key, token, BaobabJsonUtils.toJson(answer));
            }
        } finally {
            if (!kept) once.abandon(key, token);
            captured.copyBodyToResponse();
        }
    }

    private static void replay(HttpServletResponse response, @Nullable String stored) throws IOException {
        Answer answer = stored == null ? null : BaobabJsonUtils.tryFromJson(stored, Answer.class).orElse(null);
        if (answer == null) {
            problem(response, BaobabErrors.STILL_RUNNING, "The same request is still being handled. Wait a moment and send it again.");
            return;
        }
        response.setStatus(answer.status());
        if (answer.contentType() != null) response.setContentType(answer.contentType());
        if (answer.location() != null) response.setHeader("Location", answer.location());
        response.setHeader(REPLAYED, "true");
        response.getOutputStream().write(Base64.getDecoder().decode(answer.body()));
    }

    private static void problem(HttpServletResponse response, ErrorCode code, String detail) throws IOException {
        response.setStatus(code.status());
        response.setContentType("application/problem+json");
        response.getWriter().write(BaobabJsonUtils.toJson(Map.of("title", code.reason(), "status", code.status(),
                "code", code.code(), "detail", detail)));
    }

    /** The request with its body read once, so it can be fingerprinted and still read by the controller. */
    private static final class Replayable extends HttpServletRequestWrapper {
        private final byte[] body;

        Replayable(HttpServletRequest request, byte[] body) {
            super(request);
            this.body = body;
        }

        @Override
        public ServletInputStream getInputStream() {
            ByteArrayInputStream in = new ByteArrayInputStream(body);
            return new ServletInputStream() {
                @Override public boolean isFinished() { return in.available() == 0; }
                @Override public boolean isReady() { return true; }
                @Override public void setReadListener(ReadListener listener) { throw new UnsupportedOperationException(); }
                @Override public int read() { return in.read(); }
                @Override public int read(byte[] buffer, int offset, int length) { return in.read(buffer, offset, length); }
            };
        }

        @Override
        public BufferedReader getReader() {
            String encoding = getCharacterEncoding() == null ? StandardCharsets.UTF_8.name() : getCharacterEncoding();
            return new BufferedReader(new InputStreamReader(getInputStream(), Charset.forName(encoding)));
        }
    }
}
