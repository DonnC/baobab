package com.baobab.core.service;

import com.baobab.core.document.IntegrationRequest;
import com.baobab.core.exception.BaobabValidationException;
import com.baobab.core.metadata.BResourceRegistry;
import com.baobab.core.persistence.BaobabDB;
import java.util.Set;
import org.springframework.stereotype.Service;

/** Stored integration requests. {@link com.baobab.core.integration.BaobabIntegrationRequests} is the API apps use. */
@Service
public class IntegrationRequestService extends DocumentService<IntegrationRequest> {
    /** Request and response text kept per record; longer text is shortened and marked. */
    public static final int MAX_BODY_CHARS = 256 * 1024;
    public static final int MAX_ERROR_CHARS = 16 * 1024;
    private static final Set<String> DIRECTIONS = Set.of(IntegrationRequest.OUTBOUND, IntegrationRequest.INBOUND);
    private static final Set<String> STATUSES = Set.of(IntegrationRequest.PENDING, IntegrationRequest.COMPLETED,
            IntegrationRequest.FAILED, IntegrationRequest.CANCELLED);

    public IntegrationRequestService(BaobabDB db, BResourceRegistry registry) {
        super(db, registry, IntegrationRequest.class);
    }

    @Override
    protected boolean cachesDocuments() {
        return false;
    }

    @Override
    protected void beforeValidate(IntegrationRequest doc) {
        doc.setServiceName(requireText(doc.getServiceName(), "Service"));
        doc.setAction(requireText(doc.getAction(), "Action"));
        if (doc.getDirection() == null) doc.setDirection(IntegrationRequest.OUTBOUND);
        if (doc.getStatus() == null) doc.setStatus(IntegrationRequest.PENDING);
        if (!DIRECTIONS.contains(doc.getDirection())) {
            throw new BaobabValidationException("Direction must be Outbound or Inbound.");
        }
        if (!STATUSES.contains(doc.getStatus())) {
            throw new BaobabValidationException("Status must be Pending, Completed, Failed or Cancelled.");
        }
        doc.setExternalId(trimToNull(doc.getExternalId()));
        doc.setEndpoint(endpoint(doc.getEndpoint()));
        boolean shortened = Boolean.TRUE.equals(doc.getTruncated());
        String request = shorten(doc.getRequest(), MAX_BODY_CHARS);
        String response = shorten(doc.getResponse(), MAX_BODY_CHARS);
        shortened |= request != null && !request.equals(doc.getRequest()) || response != null && !response.equals(doc.getResponse());
        doc.setRequest(request);
        doc.setResponse(response);
        doc.setError(shorten(trimToNull(doc.getError()), MAX_ERROR_CHARS));
        doc.setTruncated(shortened);
    }

    private static String requireText(String value, String label) {
        String text = trimToNull(value);
        if (text == null) throw new BaobabValidationException(label + " is required.");
        return text.length() > 140 ? text.substring(0, 140) : text;
    }

    private static String trimToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    static String endpoint(String endpoint) {
        String value = trimToNull(endpoint);
        if (value == null) return null;
        int query = value.indexOf('?');
        int fragment = value.indexOf('#');
        int cut = query < 0 ? fragment : fragment < 0 ? query : Math.min(query, fragment);
        value = cut < 0 ? value : value.substring(0, cut);
        return value.length() > 500 ? value.substring(0, 500) : value;
    }

    static String shorten(String text, int max) {
        if (text == null || text.length() <= max) return text;
        return text.substring(0, max) + "\n… shortened, " + text.length() + " characters in all";
    }
}
