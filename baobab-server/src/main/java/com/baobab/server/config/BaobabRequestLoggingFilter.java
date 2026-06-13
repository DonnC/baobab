package com.baobab.server.config;

import com.baobab.core.utils.BaobabConstants;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.util.ContentCachingRequestWrapper;

import java.io.IOException;
import java.util.UUID;

@Slf4j
public class BaobabRequestLoggingFilter extends OncePerRequestFilter {

    private final BaobabRequestLoggingProperties properties;

    public BaobabRequestLoggingFilter(BaobabRequestLoggingProperties properties) {
        this.properties = properties;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return !properties.isEnabled();
    }

    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain) throws ServletException, IOException {

        ContentCachingRequestWrapper wrappedRequest = new ContentCachingRequestWrapper(request);


        String requestId = request.getHeader(BaobabConstants.HEADER_REQUEST_ID);
        if (requestId == null || requestId.isBlank()) {
            requestId = UUID.randomUUID().toString();
        }
        response.setHeader(BaobabConstants.HEADER_REQUEST_ID, requestId);
        long startedAt = System.nanoTime();
        try {
            filterChain.doFilter(wrappedRequest, response);
        } finally {

            // -- log request
            String body = new String(wrappedRequest.getContentAsByteArray(), wrappedRequest.getCharacterEncoding());
            String incomingMessage = "INCOMING REQ: requestId={} method={} path={} data={}";
            Object[] incomingArgs = {
                    requestId,
                    wrappedRequest.getMethod(),
                    wrappedRequest.getRequestURI(),
                    body.isBlank() ? "[EMPTY]" : body
            };
            log.info(incomingMessage, incomingArgs);

            // -- log response

            long elapsedMs = (System.nanoTime() - startedAt) / 1_000_000;
            String message = "requestId={} method={} path={} status={} elapsedMs={} tenant={} actor={}";
            Object[] args = {
                    requestId,
                    request.getMethod(),
                    request.getRequestURI(),
                    response.getStatus(),
                    elapsedMs,
                    valueOrDash(request.getHeader(BaobabConstants.HEADER_TENANT)),
                    valueOrDash(request.getHeader(BaobabConstants.HEADER_ACTOR))
            };
            if (elapsedMs >= properties.getSlowRequestThresholdMs()) {
                log.warn(message, args);
            } else {
                log.info(message, args);
            }
        }
    }

    private String valueOrDash(String value) {
        return value == null || value.isBlank() ? "-" : value;
    }
}
