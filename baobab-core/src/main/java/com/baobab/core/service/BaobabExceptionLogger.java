package com.baobab.core.service;

import com.baobab.core.document.ExceptionLog;
import com.baobab.core.security.TenantExecution;
import com.baobab.core.security.TenantContext;
import com.baobab.core.utils.BaobabConstants;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;

import java.io.PrintWriter;
import java.io.StringWriter;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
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
        TenantExecution execution = TenantContext.current()
                .orElseGet(this::defaultExecution);
        ExceptionLog entry = new ExceptionLog();
        if (command.entryId() != null) { entry.setId(command.entryId()); entry.setName(command.entryId().toString()); }
        entry.setTitle(command.title());
        entry.setLevel(command.level() == null || command.level().isBlank() ? "ERROR" : command.level());
        entry.setSource(command.source() == null || command.source().isBlank() ? "application" : command.source());
        entry.setErrorCode(command.errorCode());
        entry.setExceptionClass(command.exceptionClass());
        entry.setReferenceType(command.referenceType());
        entry.setReferenceId(command.referenceId());
        entry.setRequestMethod(command.requestMethod());
        entry.setRequestPath(command.requestPath());
        entry.setMessage(resolveMessage(command));
        entry.setStackTrace(command.stackTrace());
        entry.setSnapshot(writeJson(command.snapshot()));
        entry.setRequestDetails(writeJson(maskRequestDetails(command.requestDetails())));
        entry.setTenantId(execution.tenantId());
        entry.setOwner(execution.userId());
        entry.setCreatedBy(execution.userId());
        entry.setModifiedBy(execution.userId());
        return TenantContext.callAs(execution,
                () -> exceptionLogService.insert(BaobabConstants.Resources.EXCEPTION_LOG, entry));
    }

    public ExceptionLog logException(
            String title,
            String source,
            Throwable throwable,
            Map<String, Object> snapshot,
            Map<String, Object> requestDetails) {
        return log(ExceptionLogCommand.builder(title)
                .source(source)
                .throwable(throwable)
                .snapshot(snapshot)
                .requestDetails(requestDetails)
                .build());
    }

    public void logAsync(ExceptionLogCommand command) {
        TenantExecution execution = TenantContext.current()
                .orElseGet(this::defaultExecution);
        eventPublisher.publishEvent(new ExceptionLogRequestedEvent(command, execution));
    }

    private TenantExecution defaultExecution() {
        return new TenantExecution(
                BaobabConstants.DEFAULT_TENANT,
                BaobabConstants.DEFAULT_ACTOR,
                Set.of(),
                false);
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

    /** The full stack trace with causes, as printed; null for no throwable. */
    public static String stackTraceOf(Throwable throwable) {
        if (throwable == null) {
            return null;
        }
        StringWriter writer = new StringWriter();
        throwable.printStackTrace(new PrintWriter(writer));
        return writer.toString();
    }

    public static final class ExceptionLogCommand {
        private final UUID entryId;
        private final String title;
        private final String level;
        private final String source;
        private final String errorCode;
        private final String exceptionClass;
        private final String referenceType;
        private final UUID referenceId;
        private final String requestMethod;
        private final String requestPath;
        private final String message;
        private final String stackTrace;
        private final Map<String, Object> snapshot;
        private final Map<String, Object> requestDetails;

        private ExceptionLogCommand(Builder builder) {
            this.entryId = builder.entryId;
            Throwable throwable = builder.throwable;
            this.title = builder.title;
            this.level = builder.level;
            this.source = builder.source;
            this.errorCode = builder.errorCode;
            this.exceptionClass = firstNonBlank(
                    builder.exceptionClass,
                    throwable == null ? null : throwable.getClass().getName());
            this.referenceType = builder.referenceType;
            this.referenceId = builder.referenceId;
            this.requestMethod = builder.requestMethod;
            this.requestPath = builder.requestPath;
            this.message = firstNonBlank(
                    builder.message,
                    throwable == null ? null : throwable.getMessage());
            this.stackTrace = firstNonBlank(
                    builder.stackTrace,
                    stackTraceOf(throwable));
            this.snapshot = immutable(builder.snapshot);
            this.requestDetails = immutable(mergeRequestDetails(builder.requestDetails, builder.requestMethod, builder.requestPath, builder.requestQuery, builder.requestHeaders));
        }

        public static Builder builder(String title) {
            return new Builder(title);
        }

        public String title() {
            return title;
        }
        public UUID entryId() { return entryId; }

        public String level() {
            return level;
        }

        public String source() {
            return source;
        }

        public String errorCode() {
            return errorCode;
        }

        public String exceptionClass() {
            return exceptionClass;
        }

        public String referenceType() {
            return referenceType;
        }

        public UUID referenceId() {
            return referenceId;
        }

        public String requestMethod() {
            return requestMethod;
        }

        public String requestPath() {
            return requestPath;
        }

        public String message() {
            return message;
        }

        public String stackTrace() {
            return stackTrace;
        }

        public Map<String, Object> snapshot() {
            return snapshot;
        }

        public Map<String, Object> requestDetails() {
            return requestDetails;
        }

        public static final class Builder {
            private UUID entryId;
            private final String title;
            private String level;
            private String source;
            private String errorCode;
            private String exceptionClass;
            private String referenceType;
            private UUID referenceId;
            private String requestMethod;
            private String requestPath;
            private String message;
            private String stackTrace;
            private Map<String, Object> snapshot;
            private Map<String, Object> requestDetails;
            private Throwable throwable;
            private String requestQuery;
            private Map<String, Object> requestHeaders;

            private Builder(String title) {
                if (title == null || title.isBlank()) {
                    throw new IllegalArgumentException("ExceptionLogCommand title is required");
                }
                this.title = title;
            }

            public Builder level(String level) {
                this.level = level;
                return this;
            }
            /** Optional correlation identity for asynchronously referenced framework logs. */
            public Builder entryId(UUID entryId) { this.entryId=entryId; return this; }

            public Builder source(String source) {
                this.source = source;
                return this;
            }

            public Builder errorCode(String errorCode) {
                this.errorCode = errorCode;
                return this;
            }

            public Builder exceptionClass(String exceptionClass) {
                this.exceptionClass = exceptionClass;
                return this;
            }

            public Builder referenceType(String referenceType) {
                this.referenceType = referenceType;
                return this;
            }

            public Builder referenceId(UUID referenceId) {
                this.referenceId = referenceId;
                return this;
            }

            public Builder requestMethod(String requestMethod) {
                this.requestMethod = requestMethod;
                return this;
            }

            public Builder requestPath(String requestPath) {
                this.requestPath = requestPath;
                return this;
            }

            public Builder message(String message) {
                this.message = message;
                return this;
            }

            public Builder stackTrace(String stackTrace) {
                this.stackTrace = stackTrace;
                return this;
            }

            public Builder snapshot(Map<String, Object> snapshot) {
                this.snapshot = snapshot;
                return this;
            }

            public Builder requestDetails(Map<String, Object> requestDetails) {
                this.requestDetails = requestDetails;
                return this;
            }

            public Builder throwable(Throwable throwable) {
                this.throwable = throwable;
                return this;
            }

            public Builder requestContext(
                    String requestMethod,
                    String requestPath,
                    String requestQuery,
                    Map<String, Object> requestHeaders) {
                this.requestMethod = requestMethod;
                this.requestPath = requestPath;
                this.requestQuery = requestQuery;
                this.requestHeaders = requestHeaders;
                return this;
            }

            public ExceptionLogCommand build() {
                return new ExceptionLogCommand(this);
            }
        }

        private static Map<String, Object> mergeRequestDetails(
                Map<String, Object> explicitRequestDetails,
                String requestMethod,
                String requestPath,
                String requestQuery,
                Map<String, Object> requestHeaders) {
            LinkedHashMap<String, Object> merged = new LinkedHashMap<>();
            if (requestMethod != null || requestPath != null || requestQuery != null || requestHeaders != null) {
                merged.put("method", requestMethod);
                merged.put("path", requestPath);
                merged.put("query", requestQuery);
                merged.put("headers", requestHeaders == null ? Map.of() : new LinkedHashMap<>(requestHeaders));
            }
            if (explicitRequestDetails != null && !explicitRequestDetails.isEmpty()) {
                merged.putAll(explicitRequestDetails);
            }
            return merged;
        }

        private static Map<String, Object> immutable(Map<String, Object> value) {
            if (value == null || value.isEmpty()) {
                return null;
            }
            return Collections.unmodifiableMap(new LinkedHashMap<>(value));
        }

        private static String firstNonBlank(String primary, String fallback) {
            return primary != null && !primary.isBlank() ? primary : fallback;
        }
    }

    public record ExceptionLogRequestedEvent(ExceptionLogCommand command, TenantExecution execution) {
    }
}
