package com.baobab.core.service;

import com.baobab.core.document.ExceptionLog;
import com.baobab.core.exception.BaobabValidationException;
import com.baobab.core.metadata.BResourceRegistry;
import com.baobab.core.persistence.BaobabDB;
import org.springframework.stereotype.Service;

import java.util.Locale;

@Service
public class ExceptionLogService extends DocumentService<ExceptionLog> {

    public ExceptionLogService(BaobabDB baobabDB, BResourceRegistry resourceRegistry) {
        super(baobabDB, resourceRegistry, ExceptionLog.class);
    }

    @Override
    protected void beforeValidate(ExceptionLog doc) {
        doc.setTitle(requireText(doc.getTitle(), "Title"));
        doc.setLevel(normalizeLevel(doc.getLevel()));
        doc.setSource(requireText(doc.getSource(), "Source"));
        String message = doc.getMessage();
        if (message == null || message.isBlank()) {
            throw new BaobabValidationException("Message is required.");
        }
        doc.setMessage(message.trim());
        doc.setErrorCode(trimToNull(doc.getErrorCode()));
        doc.setExceptionClass(trimToNull(doc.getExceptionClass()));
        doc.setReferenceDoctype(trimToNull(doc.getReferenceDoctype()));
        doc.setRequestMethod(trimToNull(doc.getRequestMethod()));
        doc.setRequestPath(trimToNull(doc.getRequestPath()));
        doc.setStackTrace(trimToNull(doc.getStackTrace()));
        doc.setSnapshot(trimToNull(doc.getSnapshot()));
        doc.setRequestDetails(trimToNull(doc.getRequestDetails()));
    }

    private String requireText(String value, String label) {
        if (value == null || value.isBlank()) {
            throw new BaobabValidationException(label + " is required.");
        }
        return value.trim();
    }

    private String normalizeLevel(String value) {
        String normalized = value == null || value.isBlank() ? "ERROR" : value.trim().toUpperCase(Locale.ROOT);
        return switch (normalized) {
            case "TRACE", "DEBUG", "INFO", "WARN", "ERROR", "FATAL" -> normalized;
            default -> throw new BaobabValidationException("Unsupported exception level: " + normalized);
        };
    }

    private String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }
}
