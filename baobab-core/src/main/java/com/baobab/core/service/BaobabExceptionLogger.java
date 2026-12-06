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
    private java.time.Duration repeatWindow = java.time.Duration.ofMinutes(10);

    /** The same failure seen again within this window adds to one entry's count; 0 logs every occurrence. */
    @org.springframework.beans.factory.annotation.Value("${baobab.exception-log.repeat-window-seconds:600}")
    public void setRepeatWindowSeconds(long seconds) {
        this.repeatWindow = java.time.Duration.ofSeconds(Math.max(0, seconds));
    }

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
        java.time.Instant now = java.time.Instant.now();
        String fingerprint = fingerprint(command);
        if (!repeatWindow.isZero() && command.entryId() == null) {
            ExceptionLog repeated = TenantContext.callAs(execution, () -> exceptionLogService
                    .findRecent(fingerprint, now.minus(repeatWindow))
                    .filter(recent -> exceptionLogService.recordRepeat(recent, now, command.requestId(), command.clientIp()))
                    .orElse(null));
            if (repeated != null) {
                return repeated;
            }
        }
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
        entry.setSnapshot(writeJson(command.snapshot() == null ? null : mask(command.snapshot())));
        entry.setRequestDetails(writeJson(maskRequestDetails(command.requestDetails())));
        entry.setOccurrences(1);
        entry.setLastSeen(now);
        entry.setFingerprint(fingerprint);
        entry.setRootCause(command.rootCause());
        entry.setOrigin(command.origin());
        entry.setRequestId(command.requestId());
        entry.setClientIp(command.clientIp());
        entry.setUserAgent(command.userAgent());
        entry.setServer(SERVER_NAME);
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
        return mask(requestDetails);
    }

    /** Masks secrets at every depth: request headers sit in a nested map. */
    @SuppressWarnings("unchecked")
    private static Map<String, Object> mask(Map<?, ?> values) {
        Map<String, Object> masked = new LinkedHashMap<>();
        values.forEach((key, value) -> {
            String name = key == null ? "" : key.toString();
            String normalized = name.toLowerCase(java.util.Locale.ROOT);
            if (normalized.contains("authorization")
                    || normalized.contains("secret")
                    || normalized.contains("password")
                    || normalized.contains("token")
                    || normalized.contains("cookie")
                    || normalized.contains("api-key")
                    || normalized.contains("apikey")) {
                masked.put(name, "***");
            } else {
                masked.put(name, maskValue(value));
            }
        });
        return masked;
    }

    private static Object maskValue(Object value) {
        if (value instanceof Map<?,?> nested) return mask(nested);
        if (value instanceof Iterable<?> items) {
            var safe = new java.util.ArrayList<Object>();
            for (Object item : items) safe.add(maskValue(item));
            return safe;
        }
        if (value instanceof Object[] items) return java.util.Arrays.stream(items).map(BaobabExceptionLogger::maskValue).toList();
        return value;
    }

    private static final String SERVER_NAME = resolveServerName();

    private static String resolveServerName() {
        try {
            return java.net.InetAddress.getLocalHost().getHostName();
        } catch (Exception unknown) {
            return System.getenv().getOrDefault("HOSTNAME", "unknown");
        }
    }

    /**
     * What makes two failures the same: where they came from and what broke, not the values involved.
     * Ids and numbers in the path and message are ignored, so one fault hit by many records groups together.
     */
    static String fingerprint(ExceptionLogCommand command) {
        String identity = String.join("|",
                String.valueOf(command.source()),
                String.valueOf(command.title()),
                String.valueOf(command.errorCode()),
                String.valueOf(command.exceptionClass()),
                command.rootCause() == null ? "" : command.rootCause().split(":", 2)[0],
                String.valueOf(command.origin()),
                String.valueOf(command.requestMethod()),
                generalize(command.requestPath()),
                command.origin() == null ? generalize(command.message()) : "");
        try {
            byte[] digest = java.security.MessageDigest.getInstance("SHA-256")
                    .digest(identity.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            return java.util.HexFormat.of().formatHex(digest, 0, 16);
        } catch (java.security.NoSuchAlgorithmException impossible) {
            return Integer.toHexString(identity.hashCode());
        }
    }

    private static final java.util.regex.Pattern VARIABLE_PART = java.util.regex.Pattern.compile(
            "[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}|\\d+");

    private static String generalize(String text) {
        return text == null ? "" : VARIABLE_PART.matcher(text).replaceAll("#");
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
        private final String rootCause;
        private final String origin;
        private final String requestId;
        private final String clientIp;
        private final String userAgent;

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
            this.rootCause = firstNonBlank(builder.rootCause, rootCauseOf(throwable));
            this.origin = firstNonBlank(builder.origin, originOf(throwable));
            this.requestId = builder.requestId;
            this.clientIp = builder.clientIp;
            this.userAgent = firstNonBlank(builder.userAgent, header(builder.requestHeaders, "user-agent"));
        }

        public String rootCause() { return rootCause; }
        public String origin() { return origin; }
        public String requestId() { return requestId; }
        public String clientIp() { return clientIp; }
        public String userAgent() { return userAgent; }

        /** The deepest cause, as {@code Class: message}: usually what actually went wrong. */
        static String rootCauseOf(Throwable throwable) {
            if (throwable == null) {
                return null;
            }
            Throwable root = throwable;
            for (int depth = 0; root.getCause() != null && root.getCause() != root && depth < 50; depth++) {
                root = root.getCause();
            }
            String message = root.getMessage();
            return root.getClass().getName() + (message == null || message.isBlank() ? "" : ": " + message);
        }

        /**
         * The first frame of the code that failed, skipping the JDK and libraries, so a log reader goes
         * straight to the line: the deepest cause's frames first.
         */
        static String originOf(Throwable throwable) {
            java.util.List<Throwable> chain = new java.util.ArrayList<>();
            for (Throwable cause = throwable; cause != null && !chain.contains(cause) && chain.size() < 50; cause = cause.getCause()) {
                chain.add(cause);
            }
            java.util.Collections.reverse(chain);
            for (Throwable cause : chain) {
                for (StackTraceElement frame : cause.getStackTrace()) {
                    if (isOwnCode(frame.getClassName())) {
                        return frame.toString();
                    }
                }
            }
            return null;
        }

        private static boolean isOwnCode(String className) {
            return !(className.startsWith("java.") || className.startsWith("javax.") || className.startsWith("jakarta.")
                    || className.startsWith("jdk.") || className.startsWith("sun.") || className.startsWith("com.sun.")
                    || className.startsWith("org.springframework.") || className.startsWith("org.apache.")
                    || className.startsWith("com.fasterxml.") || className.startsWith("org.hibernate.")
                    || className.startsWith("org.postgresql.") || className.startsWith("org.h2.")
                    || className.startsWith("com.zaxxer.") || className.startsWith("liquibase.")
                    || className.startsWith("org.slf4j.") || className.startsWith("ch.qos.")
                    || className.contains("$$") || className.startsWith("com.baobab.server.api.BaobabApiExceptionHandler"));
        }

        private static String header(Map<String, Object> headers, String name) {
            if (headers == null) {
                return null;
            }
            for (Map.Entry<String, Object> entry : headers.entrySet()) {
                if (entry.getKey() != null && entry.getKey().equalsIgnoreCase(name) && entry.getValue() != null) {
                    return entry.getValue().toString();
                }
            }
            return null;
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
            private String rootCause;
            private String origin;
            private String requestId;
            private String clientIp;
            private String userAgent;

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

            /** The deepest cause, when no throwable is given. */
            public Builder rootCause(String rootCause) {
                this.rootCause = rootCause;
                return this;
            }

            /** Where it failed, when no throwable is given. */
            public Builder origin(String origin) {
                this.origin = origin;
                return this;
            }

            /** Who called: the request's id, the client's address and its user agent. */
            public Builder caller(String requestId, String clientIp, String userAgent) {
                this.requestId = requestId;
                this.clientIp = clientIp;
                this.userAgent = userAgent;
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
