package com.baobab.core.document;

import java.time.Instant;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import lombok.ToString;

import java.util.UUID;

@Getter
@Setter
@ToString(callSuper = true)
@NoArgsConstructor
public abstract class _ExceptionLog extends BaobabDocument {

    private String title;
    private String level;
    private String source;
    private String errorCode;
    private String referenceType;
    private UUID referenceId;
    private String requestMethod;
    private String requestPath;
    private Integer occurrences;
    private Instant lastSeen;
    private String fingerprint;
    private String origin;
    private String requestId;
    private String clientIp;
    private String server;

    public String getRootCause() {
        return readDataValue("root_cause", String.class);
    }

    public void setRootCause(String rootCause) {
        putDataValue("root_cause", rootCause);
    }

    public String getUserAgent() {
        return readDataValue("user_agent", String.class);
    }

    public void setUserAgent(String userAgent) {
        putDataValue("user_agent", userAgent);
    }

    public String getMessage() {
        return readDataValue("message", String.class);
    }

    public void setMessage(String message) {
        putDataValue("message", message);
    }

    public String getStackTrace() {
        return readDataValue("stack_trace", String.class);
    }

    public void setStackTrace(String stackTrace) {
        putDataValue("stack_trace", stackTrace);
    }

    public String getSnapshot() {
        return readDataValue("snapshot", String.class);
    }

    public void setSnapshot(String snapshot) {
        putDataValue("snapshot", snapshot);
    }

    public String getRequestDetails() {
        return readDataValue("request_details", String.class);
    }

    public void setRequestDetails(String requestDetails) {
        putDataValue("request_details", requestDetails);
    }

    public String getExceptionClass() {
        return readDataValue("exception_class", String.class);
    }

    public void setExceptionClass(String exceptionClass) {
        putDataValue("exception_class", exceptionClass);
    }
}
