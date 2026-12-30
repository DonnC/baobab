package com.baobab.server.api;

import com.baobab.core.exception.BaobabErrors;
import com.baobab.core.exception.BaobabException;
import com.baobab.core.exception.BaobabHookInvocationException;
import com.baobab.core.exception.BaobabValidationException;
import com.baobab.core.service.BaobabExceptionLogger;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.annotation.Value;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authorization.AuthorizationDeniedException;
import org.springframework.util.unit.DataSize;
import org.springframework.web.ErrorResponse;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.context.request.WebRequest;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.stream.Collectors;

@RestControllerAdvice
public class BaobabApiExceptionHandler extends ResponseEntityExceptionHandler {

    private final BaobabExceptionLogger exceptionLogger;
    private final DataSize maxFileSize;

    public BaobabApiExceptionHandler(
            BaobabExceptionLogger exceptionLogger,
            @Value("${spring.servlet.multipart.max-file-size:1MB}") DataSize maxFileSize) {
        this.exceptionLogger = exceptionLogger;
        this.maxFileSize = maxFileSize;
    }

    @ExceptionHandler(BaobabException.class)
    public ResponseEntity<ProblemDetail> handleBaobabException(
            BaobabException exception,
            WebRequest request,
            HttpServletRequest servletRequest) {
        if (exception instanceof com.baobab.core.exception.BaobabLimitReachedException limited) {
            return ResponseEntity.status(429).headers(headers -> {
                headers.set("Retry-After", Long.toString(limited.result().retryAfterSeconds()));
                headers.set("RateLimit-Limit", Long.toString(limited.result().limit()));
                headers.set("RateLimit-Remaining", "0");
                headers.set("RateLimit-Reset", Long.toString(Math.max(1, (limited.result().resetAfter().toMillis() + 999) / 1000)));
            }).body(BaobabProblem.response(exception, exception.getMessage()).getBody());
        }
        if (exception instanceof com.baobab.core.exception.BaobabPermissionDeniedException && paused(servletRequest) != null) {
            return BaobabProblem.response(new com.baobab.core.exception.BaobabMaintenanceException(paused(servletRequest)), paused(servletRequest));
        }
        if (exception instanceof BaobabHookInvocationException
                && exception.getCause() instanceof com.baobab.core.automation.AutomationException automation) {
            return handleAutomationException(automation, request);
        }
        // A rule that waited on another save (a deadlock inside a hook) is a conflict to retry, not a server fault.
        if (exception instanceof BaobabHookInvocationException && lockConflict(exception)) {
            // A rule's own conflict keeps its message; a database deadlock gets the plain "try again".
            com.baobab.core.exception.BaobabConflictException own = ownConflict(exception);
            return handleBaobabException(own != null ? own : new com.baobab.core.exception.BaobabConflictException(
                    "Someone else was saving related records at the same moment, so nothing was saved. Try again."), request, servletRequest);
        }
        if (exception.getStatusCode() >= 500
                && BaobabHookInvocationException.refusal(exception).isEmpty()) {
            queueExceptionLog("API " + exception.getClass().getSimpleName(), exception.getErrorCode(), exception, servletRequest);
        }
        if (exception instanceof BaobabHookInvocationException) {
            BaobabException refusal = BaobabHookInvocationException.refusal(exception).orElse(null);
            if (refusal != null) return BaobabProblem.response(refusal, refusal.getMessage());
        }
        BaobabUserMessages.Translation dataProblem = BaobabUserMessages.translate(exception);
        if (dataProblem != null) {
            return BaobabProblem.response(
                dataProblem.status(),
                dataProblem.message(),
                dataProblem.code());
        }
        // A server-side failure may carry SQL or stack detail: users get a reference, the log keeps the detail.
        String message = exception.getStatusCode() >= 500 ? BaobabUserMessages.unexpected(exception.code()) : exception.getMessage();
        return BaobabProblem.response(exception, message);
    }

    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<ProblemDetail> handleBadRequest(IllegalArgumentException exception, WebRequest request) {
        BaobabUserMessages.Translation dataProblem = BaobabUserMessages.translate(exception);
        return BaobabProblem.response(
                HttpStatus.BAD_REQUEST,
                dataProblem != null ? dataProblem.message() : exception.getMessage(),
                BaobabErrors.INVALID);
    }

    /**
     * Two saves waited for each other (a deadlock) or a lock could not be had: nothing was saved, and trying again
     * normally works. A conflict, not a server fault.
     */
    @ExceptionHandler(org.springframework.dao.PessimisticLockingFailureException.class)
    public ResponseEntity<ProblemDetail> handleLockConflict(org.springframework.dao.PessimisticLockingFailureException exception,
            WebRequest request, HttpServletRequest servletRequest) {
        return handleBaobabException(new com.baobab.core.exception.BaobabConflictException(
                "Someone else was saving related records at the same moment, so nothing was saved. Try again."), request, servletRequest);
    }

    @ExceptionHandler(org.springframework.dao.DataIntegrityViolationException.class)
    public ResponseEntity<ProblemDetail> handleDataIntegrity(
            org.springframework.dao.DataIntegrityViolationException exception,
            WebRequest request) {
        BaobabUserMessages.Translation translation = BaobabUserMessages.translate(exception);
        return BaobabProblem.response(
                translation.status(),
                translation.message(),
                translation.code());
    }

    @ExceptionHandler(com.baobab.core.automation.AutomationException.class)
    public ResponseEntity<ProblemDetail> handleAutomationException(
            com.baobab.core.automation.AutomationException exception, WebRequest request) {
        HttpStatus status=exception.effect()==com.baobab.core.automation.AutomationException.Effect.NONE
            ? HttpStatus.BAD_REQUEST : HttpStatus.CONFLICT;
        ProblemDetail problem = BaobabProblem.of(status, exception.getMessage(), BaobabErrors.ofStatus(status.value()));
        problem.setProperty("reason", exception.code());
        return ResponseEntity.status(status).body(problem);
    }

    /** Spring's own refusals: an unreadable body, a missing parameter, a wrong method, an unknown path or API version. */
    @Override
    protected ResponseEntity<Object> handleExceptionInternal(Exception exception, @Nullable Object body,
            HttpHeaders headers, HttpStatusCode status, WebRequest request) {
        ResponseEntity<Object> response = super.handleExceptionInternal(exception, body, headers, status, request);
        if (response != null && response.getBody() instanceof ProblemDetail problem) {
            BaobabProblem.identify(problem, BaobabErrors.ofStatus(status.value()));
        }
        return response;
    }

    @Override
    protected ResponseEntity<Object> handleHttpMessageNotReadable(HttpMessageNotReadableException exception,
            HttpHeaders headers, HttpStatusCode status, WebRequest request) {
        // Parser diagnostics can echo credential-bearing input. Never persist or return them.
        return handleExceptionInternal(exception, ProblemDetail.forStatusAndDetail(status,
                "Request body must contain valid JSON."), headers, status, request);
    }

    @Override
    protected ResponseEntity<Object> handleMaxUploadSizeExceededException(MaxUploadSizeExceededException exception,
            HttpHeaders headers, HttpStatusCode status, WebRequest request) {
        return handleExceptionInternal(exception, ProblemDetail.forStatusAndDetail(status,
                "The upload is too large. A file can be at most " + readable(maxFileSize) + "."), headers, status, request);
    }

    private static String readable(DataSize size) {
        if (size.toMegabytes() > 0) return size.toMegabytes() + " MB";
        return size.toKilobytes() > 0 ? size.toKilobytes() + " KB" : size.toBytes() + " bytes";
    }

    @ExceptionHandler({ AccessDeniedException.class, AuthorizationDeniedException.class })
    public ResponseEntity<ProblemDetail> handleAccessDenied(Exception exception, WebRequest request, HttpServletRequest servletRequest) {
        String maintenance = paused(servletRequest);
        if (maintenance != null) return BaobabProblem.response(new com.baobab.core.exception.BaobabMaintenanceException(maintenance), maintenance);
        String message = exception.getMessage() != null && !exception.getMessage().isBlank()
                ? exception.getMessage()
                : "You are not allowed to perform this action.";
        return BaobabProblem.response(
                HttpStatus.FORBIDDEN,
                message,
                BaobabErrors.NOT_ALLOWED);
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<ProblemDetail> handleUnexpected(
            Exception exception,
            WebRequest request,
            HttpServletRequest servletRequest) {
        BaobabUserMessages.Translation dataProblem = BaobabUserMessages.translate(exception);
        if (dataProblem != null && dataProblem.status().is4xxClientError()) {
            return BaobabProblem.response(
                dataProblem.status(),
                dataProblem.message(),
                dataProblem.code());
        }
        // A refusal thrown by an app, or one of Spring's that has no handler of its own.
        if (exception instanceof ErrorResponse refusal && refusal.getStatusCode().is4xxClientError()) {
            return ResponseEntity.status(refusal.getStatusCode()).headers(refusal.getHeaders()).body(BaobabProblem.identify(
                    refusal.getBody(), BaobabErrors.ofStatus(refusal.getStatusCode().value())));
        }
        queueExceptionLog("Unhandled API Exception", BaobabErrors.UNEXPECTED.code(), exception, servletRequest);
        // Never echo the exception: it can hold SQL, class names or values. The reference finds the log entry.
        String message = BaobabUserMessages.unexpected(BaobabErrors.UNEXPECTED);
        return BaobabProblem.response(
                HttpStatus.INTERNAL_SERVER_ERROR,
                message,
                BaobabErrors.UNEXPECTED);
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
                    .caller(com.baobab.core.audit.BaobabReference.current().orElse(null),
                            servletRequest.getRemoteAddr(),
                            servletRequest.getHeader("User-Agent"))
                    .build());
        } catch (Exception loggingFailure) {
            logger.warn("Failed to queue ExceptionLog entry: " + loggingFailure.getMessage());
        }
    }

    private Map<String, Object> snapshotOf(HttpServletRequest request) {
        LinkedHashMap<String, Object> snapshot = new LinkedHashMap<>();
        snapshot.put("uri", request.getRequestURI());
        snapshot.put("query", request.getQueryString());
        snapshot.put("request_id", com.baobab.core.audit.BaobabReference.current().orElse(null));
        return snapshot;
    }

    private static com.baobab.core.exception.BaobabConflictException ownConflict(Throwable error) {
        for (Throwable cause = error.getCause(); cause != null && cause != cause.getCause(); cause = cause.getCause()) {
            if (cause instanceof com.baobab.core.exception.BaobabConflictException conflict) return conflict;
        }
        return null;
    }

    /** The maintenance message when this request's change was paused, else null. */
    private static String paused(HttpServletRequest request) {
        return request != null && request.getAttribute(com.baobab.core.exception.BaobabMaintenanceException.REQUEST_ATTRIBUTE) instanceof String message
                ? message : null;
    }

    private static boolean lockConflict(Throwable error) {
        for (Throwable cause = error.getCause(); cause != null && cause != cause.getCause(); cause = cause.getCause()) {
            if (cause instanceof org.springframework.dao.PessimisticLockingFailureException) return true;
            if (cause instanceof com.baobab.core.exception.BaobabConflictException) return true;
        }
        return false;
    }
}
