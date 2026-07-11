package com.baobab.core.service;

import com.baobab.core.document.ExceptionLog;
import com.baobab.core.security.TenantContext;
import com.baobab.core.utils.BaobabConstants;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;

import java.io.PrintWriter;
import java.io.StringWriter;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

@Service
public class BaobabExceptionLogger {

    private final ExceptionLogService exceptionLogService;
    private final ObjectMapper objectMapper;
    private final ApplicationEventPublisher eventPublisher;

    public BaobabExceptionLogger(
            ExceptionLogService exceptionLogService,
            ObjectMapper objectMapper,
            ApplicationEventPublisher eventPublisher) {
        this.exceptionLogService = exceptionLogService;
        this.objectMapper = objectMapper;
        this.eventPublisher = eventPublisher;
    }

    public ExceptionLog log(ExceptionLogCommand command) {
        ExceptionLog entry = new ExceptionLog();
        entry.setTitle(command.title());
        entry.setLevel(command.level() == null || command.level().isBlank() ? "ERROR" : command.level());
        entry.setSource(command.source() == null || command.source().isBlank() ? "application" : command.source());
        entry.setErrorCode(command.errorCode());
        entry.setExceptionClass(command.exceptionClass());
        entry.setReferenceDoctype(command.referenceDoctype());
        entry.setReferenceId(command.referenceId());
        entry.setRequestMethod(command.requestMethod());
        entry.setRequestPath(command.requestPath());
        entry.setMessage(resolveMessage(command));
        entry.setStackTrace(command.stackTrace());
        entry.setSnapshot(writeJson(command.snapshot()));
        entry.setRequestDetails(writeJson(maskRequestDetails(command.requestDetails())));
        return exceptionLogService.insert(BaobabConstants.Resources.EXCEPTION_LOG, entry);
    }

    public ExceptionLog logException(
            String title,
            String source,
            Throwable throwable,
            Map<String, Object> snapshot,
            Map<String, Object> requestDetails) {
        return log(new ExceptionLogCommand(
                title,
                "ERROR",
                source,
                null,
                throwable == null ? null : throwable.getClass().getName(),
                null,
                null,
                null,
                null,
                throwable == null ? null : throwable.getMessage(),
                stackTraceOf(throwable),
                snapshot,
                requestDetails));
    }

    public void logAsync(ExceptionLogCommand command) {
        eventPublisher.publishEvent(new ExceptionLogRequestedEvent(command));
    }

    private String resolveMessage(ExceptionLogCommand command) {
        if (command.message() != null && !command.message().isBlank()) {
            return command.message();
        }
        if (command.stackTrace() != null && !command.stackTrace().isBlank()) {
            return command.stackTrace().lines().findFirst().orElse("Unhandled exception");
        }
        return "Unhandled exception";
    }

    private Map<String, Object> maskRequestDetails(Map<String, Object> requestDetails) {
        if (requestDetails == null || requestDetails.isEmpty()) {
            return Map.of(
                    "tenant", TenantContext.current().map(execution -> execution.tenantId()).orElse(BaobabConstants.DEFAULT_TENANT));
        }
        Map<String, Object> masked = new LinkedHashMap<>();
        requestDetails.forEach((key, value) -> {
            String normalized = key == null ? "" : key.toLowerCase();
            if (normalized.contains("authorization")
                    || normalized.contains("secret")
                    || normalized.contains("password")
                    || normalized.contains("token")) {
                masked.put(key, "***");
            } else {
                masked.put(key, value);
            }
        });
        return masked;
    }

    private String writeJson(Object value) {
        if (value == null) {
            return null;
        }
        try {
            return objectMapper.writerWithDefaultPrettyPrinter().writeValueAsString(value);
        } catch (JsonProcessingException exception) {
            return String.valueOf(value);
        }
    }

    private String stackTraceOf(Throwable throwable) {
        if (throwable == null) {
            return null;
        }
        StringWriter writer = new StringWriter();
        throwable.printStackTrace(new PrintWriter(writer));
        return writer.toString();
    }

    public record ExceptionLogCommand(
            String title,
            String level,
            String source,
            String errorCode,
            String exceptionClass,
            String referenceDoctype,
            UUID referenceId,
            String requestMethod,
            String requestPath,
            String message,
            String stackTrace,
            Map<String, Object> snapshot,
            Map<String, Object> requestDetails) {
    }

    public record ExceptionLogRequestedEvent(ExceptionLogCommand command) {
    }
}
