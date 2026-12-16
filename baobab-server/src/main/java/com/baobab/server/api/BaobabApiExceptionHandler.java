package com.baobab.server.api;

import com.baobab.core.exception.BaobabException;
import com.baobab.core.exception.BaobabHookInvocationException;
import com.baobab.core.exception.BaobabValidationException;
import com.baobab.core.service.BaobabExceptionLogger;
import jakarta.servlet.http.HttpServletRequest;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authorization.AuthorizationDeniedException;
import org.springframework.util.unit.DataSize;
import org.springframework.web.ErrorResponse;
import org.springframework.web.servlet.resource.NoResourceFoundException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.multipart.support.MissingServletRequestPartException;
import org.springframework.web.context.request.WebRequest;

import java.time.Instant;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.stream.Collectors;

@RestControllerAdvice
@Slf4j
public class BaobabApiExceptionHandler {

    private final BaobabExceptionLogger exceptionLogger;
    private final DataSize maxFileSize;

    public BaobabApiExceptionHandler(
            BaobabExceptionLogger exceptionLogger,
            @Value("${spring.servlet.multipart.max-file-size:1MB}") DataSize maxFileSize) {
        this.exceptionLogger = exceptionLogger;
        this.maxFileSize = maxFileSize;
    }

    @ExceptionHandler(BaobabException.class)
    public ResponseEntity<BaobabErrorResponse> handleBaobabException(
            BaobabException exception,
            WebRequest request,
            HttpServletRequest servletRequest) {
        if (exception instanceof BaobabHookInvocationException
                && exception.getCause() instanceof com.baobab.core.automation.AutomationException automation) {
            return handleAutomationException(automation, request);
        }
        if (exception.getStatusCode() >= 500
                && !(exception.getCause() instanceof BaobabValidationException)) {
            queueExceptionLog("API " + exception.getClass().getSimpleName(), exception.getErrorCode(), exception, servletRequest);
        }
        if (exception instanceof BaobabHookInvocationException
                && exception.getCause() instanceof BaobabValidationException validationException) {
            return buildResponse(
                    HttpStatus.valueOf(validationException.getStatusCode()),
                    validationException.getStatusReason(),
                    validationException.getMessage(),
                    request,
                    validationException.getErrorCode());
        }
        BaobabUserMessages.Translation dataProblem = BaobabUserMessages.translate(exception);
        if (dataProblem != null) {
            return buildResponse(dataProblem.status(), dataProblem.status().getReasonPhrase(), dataProblem.message(),
                    request, dataProblem.code());
        }
        // A server-side failure may carry SQL or stack detail: users get a reference, the log keeps the detail.
        String message = exception.getStatusCode() >= 500 ? BaobabUserMessages.unexpected() : exception.getMessage();
        return buildResponse(
                HttpStatus.valueOf(exception.getStatusCode()),
                exception.getStatusReason(),
                message,
                request,
                exception.getErrorCode());
    }

    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<BaobabErrorResponse> handleBadRequest(IllegalArgumentException exception, WebRequest request) {
        BaobabUserMessages.Translation dataProblem = BaobabUserMessages.translate(exception);
        return buildResponse(
                HttpStatus.BAD_REQUEST,
                HttpStatus.BAD_REQUEST.getReasonPhrase(),
                dataProblem != null ? dataProblem.message() : exception.getMessage(),
                request,
                new BaobabValidationException("").getErrorCode());
    }

    @ExceptionHandler(org.springframework.dao.DataIntegrityViolationException.class)
    public ResponseEntity<BaobabErrorResponse> handleDataIntegrity(
            org.springframework.dao.DataIntegrityViolationException exception,
            WebRequest request) {
        BaobabUserMessages.Translation translation = BaobabUserMessages.translate(exception);
        return buildResponse(translation.status(), translation.status().getReasonPhrase(), translation.message(),
                request, translation.code());
    }

    @ExceptionHandler(com.baobab.core.automation.AutomationException.class)
    public ResponseEntity<BaobabErrorResponse> handleAutomationException(
            com.baobab.core.automation.AutomationException exception, WebRequest request) {
        HttpStatus status=exception.effect()==com.baobab.core.automation.AutomationException.Effect.NONE
            ? HttpStatus.BAD_REQUEST : HttpStatus.CONFLICT;
        return buildResponse(status,status.getReasonPhrase(),exception.getMessage(),request,exception.code());
    }

    @ExceptionHandler(org.springframework.http.converter.HttpMessageNotReadableException.class)
    public ResponseEntity<BaobabErrorResponse> handleUnreadableBody(WebRequest request) {
        // Parser diagnostics can echo credential-bearing input. Never persist or return them.
        return buildResponse(HttpStatus.BAD_REQUEST, "Bad Request", "Request body must contain valid JSON.",
                request, "ERR-HTTP-400");
    }

    @ExceptionHandler({ MissingServletRequestParameterException.class, MissingServletRequestPartException.class })
    public ResponseEntity<BaobabErrorResponse> handleMissingParameter(Exception exception, WebRequest request) {
        return buildResponse(HttpStatus.BAD_REQUEST, HttpStatus.BAD_REQUEST.getReasonPhrase(), exception.getMessage(),
                request, "ERR-HTTP-400");
    }

    @ExceptionHandler(MaxUploadSizeExceededException.class)
    public ResponseEntity<BaobabErrorResponse> handleUploadTooLarge(WebRequest request) {
        return buildResponse(HttpStatus.PAYLOAD_TOO_LARGE, HttpStatus.PAYLOAD_TOO_LARGE.getReasonPhrase(),
                "The upload is too large. A file can be at most " + readable(maxFileSize) + ".",
                request, "ERR-HTTP-413");
    }

    private static String readable(DataSize size) {
        if (size.toMegabytes() > 0) return size.toMegabytes() + " MB";
        return size.toKilobytes() > 0 ? size.toKilobytes() + " KB" : size.toBytes() + " bytes";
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
        BaobabUserMessages.Translation dataProblem = BaobabUserMessages.translate(exception);
        if (dataProblem != null && dataProblem.status().is4xxClientError()) {
            return buildResponse(dataProblem.status(), dataProblem.status().getReasonPhrase(), dataProblem.message(),
                    request, dataProblem.code());
        }
        // Spring's own refusals: a wrong method or content type, an API version nobody offers.
        if (exception instanceof ErrorResponse refusal && HttpStatus.resolve(refusal.getStatusCode().value()) instanceof HttpStatus status
                && status.is4xxClientError()) {
            String detail = refusal.getBody().getDetail();
            return buildResponse(status, status.getReasonPhrase(), detail != null ? detail : status.getReasonPhrase(),
                    request, "ERR-HTTP-" + status.value());
        }
        queueExceptionLog("Unhandled API Exception", "ERR-SYS-999", exception, servletRequest);
        // Never echo the exception: it can hold SQL, class names or values. The reference finds the log entry.
        String message = BaobabUserMessages.unexpected();
        return buildResponse(
                HttpStatus.INTERNAL_SERVER_ERROR,
                HttpStatus.INTERNAL_SERVER_ERROR.getReasonPhrase(),
                message,
                request,
                "ERR-SYS-999");
    }

    private void queueExceptionLog(String title, String errorCode, Exception exception, HttpServletRequest servletRequest) {
        try {
            exceptionLogger.logAsync(BaobabExceptionLogger.ExceptionLogCommand.builder(title)
                    .source("api")
                    .errorCode(errorCode)
                    .throwable(exception)
                    .requestContext(
                            servletRequest.getMethod(),
                            servletRequest.getRequestURI(),
                            servletRequest.getQueryString(),
                            Collections.list(servletRequest.getHeaderNames()).stream()
                                    .collect(Collectors.toMap(
                                            header -> header,
                                            servletRequest::getHeader,
                                            (left, right) -> left,
                                            LinkedHashMap::new)))
                    .snapshot(snapshotOf(servletRequest))
                    .caller(org.slf4j.MDC.get(com.baobab.core.utils.BaobabConstants.Logging.MDC_REQUEST_ID),
                            servletRequest.getRemoteAddr(),
                            servletRequest.getHeader("User-Agent"))
                    .build());
        } catch (Exception loggingFailure) {
            log.warn("Failed to queue ExceptionLog entry: {}", loggingFailure.getMessage());
        }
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

    private Map<String, Object> snapshotOf(HttpServletRequest request) {
        LinkedHashMap<String, Object> snapshot = new LinkedHashMap<>();
        snapshot.put("uri", request.getRequestURI());
        snapshot.put("query", request.getQueryString());
        snapshot.put("request_id", org.slf4j.MDC.get(com.baobab.core.utils.BaobabConstants.Logging.MDC_REQUEST_ID));
        return snapshot;
    }
}
