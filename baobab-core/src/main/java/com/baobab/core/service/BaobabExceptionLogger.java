package com.baobab.core.service;

import com.baobab.core.audit.AuditExecutionContext;
import com.baobab.core.audit.BaobabReference;
import com.baobab.core.document.ExceptionLog;
import com.baobab.core.metrics.BaobabMetrics;
import com.baobab.core.security.TenantExecution;
import com.baobab.core.security.TenantContext;
import com.baobab.core.shared.BaobabSharedStore;
import com.baobab.core.stream.BaobabOnStream;
import com.baobab.core.stream.BaobabStreams;
import com.baobab.core.stream.StreamEvent;
import com.baobab.core.utils.BaobabConstants;
import com.baobab.core.utils.BaobabSecretUtils;
import java.net.InetAddress;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicLong;
import java.util.regex.Pattern;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;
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
@Slf4j
public class BaobabExceptionLogger {

    private final ExceptionLogService exceptionLogService;
    private final ObjectMapper objectMapper;
    private final ApplicationEventPublisher eventPublisher;
    private Duration repeatWindow = Duration.ofMinutes(10);

    /** The same failure seen again within this window adds to one entry's count; 0 logs every occurrence. */
    @Value("${baobab.exception-log.repeat-window-seconds:600}")
    public void setRepeatWindowSeconds(long seconds) {
        this.repeatWindow = Duration.ofSeconds(Math.max(0, seconds));
    }

    public BaobabExceptionLogger(
            ExceptionLogService exceptionLogService,
            ObjectMapper objectMapper,
            ApplicationEventPublisher eventPublisher) {
        this.exceptionLogService = exceptionLogService;
        this.objectMapper = objectMapper;
        this.eventPublisher = eventPublisher;
    }

    /** Explicit blocking persistence, returning the stored or aggregated entry. */
    public ExceptionLog logSync(ExceptionLogCommand command) {
        TenantExecution execution = TenantContext.current()
                .orElseGet(this::defaultExecution);
        Instant now = Instant.now();
        String fingerprint = fingerprint(command);
        markIssue(fingerprint);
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

    public void logException(
            String title,
            String source,
            Throwable throwable,
            Map<String, Object> snapshot,
            Map<String, Object> requestDetails) {
        log(ExceptionLogCommand.builder(title)
                .source(source)
                .throwable(throwable)
                .snapshot(snapshot)
                .requestDetails(requestDetails)
                .build());
    }

    /** Default fire-and-forget submission; use logSync when a stored result is required. */
    public void log(ExceptionLogCommand command) {logAsync(command);}

    @Autowired(required=false)
    private BaobabMetrics metrics;
    private final AtomicLong lastAsyncFailureLog = new AtomicLong();

    /** Stream that carries failures to whichever server writes them, when Redis is on. */
    public static final String STREAM = "baobab.exceptions";
    /** Newest failures the stream keeps, about; stack traces make them larger than audit events. */
    static final long STREAM_KEEP = 20_000;
    private BaobabStreams streams;
    private BaobabSharedStore shared;

    @Autowired(required = false)
    void streams(BaobabStreams streams, BaobabSharedStore shared) {
        this.streams = streams;
        this.shared = shared;
    }

    /**
     * Records the failure without waiting. With Redis it goes on the {@link #STREAM} stream, so it survives this server
     * stopping and any server writes it; otherwise, or when Redis cannot take it, a bounded queue on this server does.
     */
    public void logAsync(ExceptionLogCommand command) {
        markIssue(fingerprint(command));
        TenantExecution execution = TenantContext.current()
                .orElseGet(this::defaultExecution);
        if (streamed(command, execution)) return;
        try {eventPublisher.publishEvent(new ExceptionLogRequestedEvent(command, execution));}
        catch (RuntimeException failure) {
            if(metrics!=null) metrics.incrementCounter(BaobabConstants.Metrics.EXCEPTION_LOG_CAPTURE_FAILURE,Map.of("reason","queue"));
            long now=System.currentTimeMillis(),previous=lastAsyncFailureLog.get();
            if(now-previous>=60000 && lastAsyncFailureLog.compareAndSet(previous,now))
                log.error("Exception log queue unavailable; failureType={}",failure.getClass().getSimpleName());
        }
    }

    private boolean streamed(ExceptionLogCommand command, TenantExecution execution) {
        if (streams == null || shared == null || !shared.sharedBetweenServers()) return false;
        try {
            Map<String, Object> event = new LinkedHashMap<>();
            event.put("user", execution.userId());
            event.put("system", execution.systemMode());
            event.put("title", command.title());
            event.put("level", command.level());
            event.put("source", command.source());
            event.put("errorCode", command.errorCode());
            event.put("exceptionClass", command.exceptionClass());
            event.put("referenceType", command.referenceType());
            event.put("referenceId", command.referenceId() == null ? null : command.referenceId().toString());
            event.put("requestMethod", command.requestMethod());
            event.put("requestPath", command.requestPath());
            event.put("message", command.message());
            event.put("stackTrace", command.stackTrace());
            event.put("snapshot", command.snapshot());
            event.put("requestDetails", command.requestDetails());
            event.put("rootCause", command.rootCause());
            event.put("origin", command.origin());
            event.put("requestId", command.requestId());
            event.put("clientIp", command.clientIp());
            event.put("userAgent", command.userAgent());
            event.values().removeIf(Objects::isNull);
            TenantContext.runAs(execution, () -> streams.named(STREAM).keepingAbout(STREAM_KEEP).add(event));
            return true;
        } catch (RuntimeException unavailable) {
            return false;   // too large for a stream event, or Redis away: this server's queue writes it
        }
    }

    /** Writes a failure taken from the stream, on whichever server took it, as the person it happened to. */
    @SuppressWarnings("unchecked")
    @BaobabOnStream(stream = STREAM, group = "exception-writer")
    public void writeFromStream(StreamEvent event) {
        Map<String, Object> data = event.data();
        if (event.workspace() == null || data.get("title") == null) return;
        String reference = text(data, "referenceId");
        ExceptionLogCommand command = ExceptionLogCommand.builder(text(data, "title"))
                .level(text(data, "level")).source(text(data, "source")).errorCode(text(data, "errorCode"))
                .exceptionClass(text(data, "exceptionClass")).referenceType(text(data, "referenceType"))
                .referenceId(reference == null ? null : UUID.fromString(reference))
                .requestMethod(text(data, "requestMethod")).requestPath(text(data, "requestPath"))
                .message(text(data, "message")).stackTrace(text(data, "stackTrace"))
                .snapshot(data.get("snapshot") instanceof Map<?, ?> map ? (Map<String, Object>) map : null)
                .requestDetails(data.get("requestDetails") instanceof Map<?, ?> map ? (Map<String, Object>) map : null)
                .rootCause(text(data, "rootCause")).origin(text(data, "origin"))
                .caller(text(data, "requestId"), text(data, "clientIp"), text(data, "userAgent"))
                .build();
        String user = text(data, "user");
        TenantExecution as = new TenantExecution(event.workspace(), user == null ? BaobabConstants.DEFAULT_ACTOR : user, Set.of(),
                Boolean.TRUE.equals(data.get("system")));
        TenantContext.runAs(as, () -> logSync(command));
    }

    private static String text(Map<String, Object> data, String key) {
        Object value = data.get(key);
        return value == null ? null : value.toString();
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

    private static Map<String,Object> mask(Map<?,?> values) {
        return BaobabSecretUtils.mask(values);
    }

    private static final String SERVER_NAME = resolveServerName();

    private static String resolveServerName() {
        try {
            return InetAddress.getLocalHost().getHostName();
        } catch (Exception unknown) {
            return System.getenv().getOrDefault("HOSTNAME", "unknown");
        }
    }

    /** Ties the running request to the failure, so its reference still finds the entry once newer ones are counted on it. */
    private static void markIssue(String fingerprint) {
        AuditExecutionContext.current()
                .ifPresent(state -> state.issue = BaobabReference.issue(fingerprint));
    }

    /**
     * What makes two failures the same: where they came from and what broke, not the values involved.
     * Ids and numbers in the path and message are ignored, so one fault hit by many records groups together.
     */
    static String fingerprint(ExceptionLogCommand command) {
        String identity = String.join("|",
                String.valueOf(command.source()),
                generalize(command.title()),
                String.valueOf(command.errorCode()),
                String.valueOf(command.exceptionClass()),
                command.rootCause() == null ? "" : command.rootCause().split(":", 2)[0],
                String.valueOf(command.origin()),
                String.valueOf(command.requestMethod()),
                generalize(command.requestPath()),
                command.origin() == null ? generalize(command.message()) : "");
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(identity.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest, 0, 16);
        } catch (NoSuchAlgorithmException impossible) {
            return Integer.toHexString(identity.hashCode());
        }
    }

    private static final Pattern VARIABLE_PART = Pattern.compile(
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
        } catch (JacksonException exception) {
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
            this.requestId = firstNonBlank(builder.requestId, BaobabReference.current().orElse(null));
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
            List<Throwable> chain = new ArrayList<>();
            for (Throwable cause = throwable; cause != null && !chain.contains(cause) && chain.size() < 50; cause = cause.getCause()) {
                chain.add(cause);
            }
            Collections.reverse(chain);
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
