package com.baobab.server.api;

import com.baobab.core.exception.BaobabException;
import com.baobab.core.exception.BaobabHookInvocationException;
import com.baobab.core.exception.BaobabValidationException;
import com.baobab.core.service.BaobabExceptionLogger;
import jakarta.servlet.http.HttpServletRequest;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authorization.AuthorizationDeniedException;
import org.springframework.web.servlet.resource.NoResourceFoundException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.WebRequest;

import java.time.Instant;

@RestControllerAdvice
@Slf4j
public class BaobabApiExceptionHandler {

    private final BaobabExceptionLogger exceptionLogger;

    public BaobabApiExceptionHandler(BaobabExceptionLogger exceptionLogger) {
        this.exceptionLogger = exceptionLogger;
    }

    @ExceptionHandler(BaobabException.class)
    public ResponseEntity<BaobabErrorResponse> handleBaobabException(BaobabException exception, WebRequest request) {
        if (exception instanceof BaobabHookInvocationException
                && exception.getCause() instanceof BaobabValidationException validationException) {
            return buildResponse(
                    HttpStatus.valueOf(validationException.getStatusCode()),
                    validationException.getStatusReason(),
                    validationException.getMessage(),
                    request,
                    validationException.getErrorCode());
        }
        return buildResponse(
                HttpStatus.valueOf(exception.getStatusCode()),
                exception.getStatusReason(),
                exception.getMessage(),
                request,
                exception.getErrorCode());
    }

    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<BaobabErrorResponse> handleBadRequest(IllegalArgumentException exception, WebRequest request) {
        return buildResponse(
                HttpStatus.BAD_REQUEST,
                HttpStatus.BAD_REQUEST.getReasonPhrase(),
                exception.getMessage(),
                request,
                new BaobabValidationException(exception.getMessage()).getErrorCode());
    }

    @ExceptionHandler(NoResourceFoundException.class)
    public ResponseEntity<BaobabErrorResponse> handleNotFound(NoResourceFoundException exception, WebRequest request) {
        return buildResponse(
                HttpStatus.NOT_FOUND,
                HttpStatus.NOT_FOUND.getReasonPhrase(),
                exception.getMessage(),
                request,
                "ERR-HTTP-404");
    }

    @ExceptionHandler({ AccessDeniedException.class, AuthorizationDeniedException.class })
    public ResponseEntity<BaobabErrorResponse> handleAccessDenied(Exception exception, WebRequest request) {
        String message = exception.getMessage() != null && !exception.getMessage().isBlank()
                ? exception.getMessage()
                : "You are not allowed to perform this action.";
        return buildResponse(
                HttpStatus.FORBIDDEN,
                HttpStatus.FORBIDDEN.getReasonPhrase(),
                message,
                request,
                "ERR-AUTH-002");
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<BaobabErrorResponse> handleUnexpected(
            Exception exception,
            WebRequest request,
            HttpServletRequest servletRequest) {
        log.error("Unhandled API exception for {}", request.getDescription(false), exception);
        try {
            exceptionLogger.logAsync(new BaobabExceptionLogger.ExceptionLogCommand(
                    "Unhandled API Exception",
                    "ERROR",
                    "api",
                    "ERR-SYS-999",
                    exception.getClass().getName(),
                    null,
                    null,
                    servletRequest.getMethod(),
                    servletRequest.getRequestURI(),
                    exception.getMessage(),
                    stackTraceOf(exception),
                    java.util.Map.of(
                            "uri", servletRequest.getRequestURI(),
                            "query", servletRequest.getQueryString()),
                    java.util.Map.of(
                            "method", servletRequest.getMethod(),
                            "path", servletRequest.getRequestURI(),
                            "query", servletRequest.getQueryString(),
                            "headers", java.util.Collections.list(servletRequest.getHeaderNames()).stream()
                                    .collect(java.util.stream.Collectors.toMap(
                                            header -> header,
                                            servletRequest::getHeader,
                                            (left, right) -> left,
                                            java.util.LinkedHashMap::new)))));
        } catch (Exception loggingFailure) {
            log.warn("Failed to queue ExceptionLog entry: {}", loggingFailure.getMessage());
        }
        String message = exception.getMessage() != null && !exception.getMessage().isBlank()
                ? exception.getMessage()
                : "An unexpected server error occurred. Please check logs.";
        return buildResponse(
                HttpStatus.INTERNAL_SERVER_ERROR,
                HttpStatus.INTERNAL_SERVER_ERROR.getReasonPhrase(),
                message,
                request,
                "ERR-SYS-999");
    }

    private ResponseEntity<BaobabErrorResponse> buildResponse(
            HttpStatus status,
            String reason,
            String message,
            WebRequest request,
            String code) {
        return ResponseEntity.status(status).body(new BaobabErrorResponse(
                Instant.now().toString(),
                status.value(),
                reason,
                message,
                request.getDescription(false).replace("uri=", ""),
                code));
    }

    private String stackTraceOf(Throwable throwable) {
        java.io.StringWriter writer = new java.io.StringWriter();
        throwable.printStackTrace(new java.io.PrintWriter(writer));
        return writer.toString();
    }
}
