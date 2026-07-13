package com.baobab.server.config;

import com.baobab.core.utils.BaobabConstants;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.extern.slf4j.Slf4j;
import org.slf4j.MDC;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.util.ContentCachingRequestWrapper;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.UUID;

@Slf4j
public class BaobabRequestLoggingFilter extends OncePerRequestFilter {

    private final BaobabRequestLoggingProperties properties;
    private final BaobabLogOriginResolver logOriginResolver;

    public BaobabRequestLoggingFilter(
            BaobabRequestLoggingProperties properties,
            BaobabLogOriginResolver logOriginResolver) {
        this.properties = properties;
        this.logOriginResolver = logOriginResolver;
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
        String tenant = valueOrDefault(request.getHeader(BaobabConstants.HEADER_TENANT), BaobabConstants.DEFAULT_TENANT);
        String actor = valueOrDefault(request.getHeader(BaobabConstants.HEADER_ACTOR), BaobabConstants.DEFAULT_ACTOR);
        String origin = logOriginResolver.resolve(wrappedRequest.getRequestURI());
        long startedAt = System.nanoTime();
        putMdc(requestId, tenant, actor, origin);
        try {
            filterChain.doFilter(wrappedRequest, response);
        } finally {
            String charset = wrappedRequest.getCharacterEncoding() == null
                    ? StandardCharsets.UTF_8.name()
                    : wrappedRequest.getCharacterEncoding();
            String body = new String(wrappedRequest.getContentAsByteArray(), charset);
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
                    tenant,
                    actor
            };
            if (elapsedMs >= properties.getSlowRequestThresholdMs()) {
                log.warn(message, args);
            } else {
                log.info(message, args);
            }
            clearMdc();
        }
    }

    private void putMdc(String requestId, String tenant, String actor, String origin) {
        MDC.put(BaobabConstants.Logging.MDC_REQUEST_ID, requestId);
        MDC.put(BaobabConstants.Logging.MDC_TENANT, tenant);
        MDC.put(BaobabConstants.Logging.MDC_ACTOR, actor);
        MDC.put(BaobabConstants.Logging.MDC_ORIGIN, origin);
    }

    private void clearMdc() {
        MDC.remove(BaobabConstants.Logging.MDC_REQUEST_ID);
        MDC.remove(BaobabConstants.Logging.MDC_TENANT);
        MDC.remove(BaobabConstants.Logging.MDC_ACTOR);
        MDC.remove(BaobabConstants.Logging.MDC_ORIGIN);
    }

    private String valueOrDefault(String value, String fallback) {
        return value == null || value.isBlank() ? fallback : value;
    }
}
