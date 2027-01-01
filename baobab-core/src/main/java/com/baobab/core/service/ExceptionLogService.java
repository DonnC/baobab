package com.baobab.core.service;

import com.baobab.core.document.ExceptionLog;
import com.baobab.core.exception.BaobabValidationException;
import com.baobab.core.metadata.BResourceDefinition;
import com.baobab.core.metadata.BResourceRegistry;
import com.baobab.core.persistence.FilterCriterion;
import com.baobab.core.persistence.SqlFilterOperator;
import com.baobab.core.persistence.BaobabDB;
import com.baobab.core.utils.BaobabConstants;
import java.time.Instant;
import java.util.HashMap;
import java.util.Optional;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Locale;
import java.util.Map;

import static com.baobab.core.utils.BaobabTextUtils.requireText;
import static com.baobab.core.utils.BaobabTextUtils.trimToNull;

@Service
public class ExceptionLogService extends DocumentService<ExceptionLog> {

    public ExceptionLogService(BaobabDB baobabDB, BResourceRegistry resourceRegistry) {
        super(baobabDB, resourceRegistry, ExceptionLog.class);
    }

    @Override
    protected boolean cachesDocuments() { return false; }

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
        doc.setReferenceType(trimToNull(doc.getReferenceType()));
        doc.setRequestMethod(trimToNull(doc.getRequestMethod()));
        doc.setRequestPath(trimToNull(doc.getRequestPath()));
        doc.setStackTrace(trimToNull(doc.getStackTrace()));
        doc.setSnapshot(trimToNull(doc.getSnapshot()));
        doc.setRequestDetails(trimToNull(doc.getRequestDetails()));
    }

    /**
     * The entry for the same failure seen since {@code since}, if any: repeats are counted on it instead of
     * filling the log with copies.
     */
    public Optional<ExceptionLog> findRecent(String fingerprint, Instant since) {
        return getList(BaobabConstants.Resources.EXCEPTION_LOG, List.of(
                new FilterCriterion("fingerprint", SqlFilterOperator.EQ, fingerprint),
                new FilterCriterion("last_seen", SqlFilterOperator.GTE, since)), 1, 0).stream().findFirst();
    }

    /**
     * Counts one more occurrence on {@code entry}, keeping the latest request's identity. Safe across servers:
     * the count only moves from the value read, and a lost race re-reads and tries again.
     *
     * @return false when the entry is gone, so the caller logs a new one
     */
    public boolean recordRepeat(ExceptionLog entry, Instant seenAt, String requestId, String clientIp) {
        BResourceDefinition definition = resourceRegistry.getRequired(BaobabConstants.Resources.EXCEPTION_LOG);
        ExceptionLog current = entry;
        for (int attempt = 0; attempt < 5 && current != null; attempt++) {
            int seen = current.getOccurrences() == null ? 1 : current.getOccurrences();
            Map<String, Object> expected = new HashMap<>();
            expected.put("occurrences", current.getOccurrences());
            Map<String, Object> changes = new HashMap<>();
            changes.put("occurrences", seen + 1);
            changes.put("last_seen", seenAt);
            changes.put("request_id", requestId);
            changes.put("client_ip", clientIp);
            if (baobabDB.updateIf(definition, current.getName(), expected, changes)) {
                current.setOccurrences(seen + 1);
                current.setLastSeen(seenAt);
                return true;
            }
            // Read from the table, not a cache, so the next attempt starts from the stored count.
            current = getList(BaobabConstants.Resources.EXCEPTION_LOG, List.of(
                    new FilterCriterion("name", SqlFilterOperator.EQ, current.getName())), 1, 0).stream().findFirst().orElse(null);
        }
        return current != null;
    }

    private String normalizeLevel(String value) {
        String normalized = value == null || value.isBlank() ? "ERROR" : value.trim().toUpperCase(Locale.ROOT);
        return switch (normalized) {
            case "TRACE", "DEBUG", "INFO", "WARN", "ERROR", "FATAL" -> normalized;
            default -> throw new BaobabValidationException("Unsupported exception level: " + normalized);
        };
    }
}
