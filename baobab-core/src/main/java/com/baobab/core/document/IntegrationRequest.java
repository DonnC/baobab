package com.baobab.core.document;

import com.baobab.core.utils.BaobabJsonUtils;

/**
 * One call to or from another system, kept so the code that made it, or a person, can look at it later. It is a
 * plain record: saving one sends nothing, waits for nothing and retries nothing.
 *
 * <pre>{@code
 * IntegrationRequest sent = Baobab.integrationRequests().save(
 *         IntegrationRequest.outbound("fiscal", "submit-receipt").about(receipt).request(payload));
 * // ... call the other system ...
 * Baobab.integrationRequests().completed(sent.getName(), 200, answer);
 * }</pre>
 */
public class IntegrationRequest extends _IntegrationRequest {
    public static final String SERVICE = "service_name";
    public static final String ACTION = "action";
    public static final String DIRECTION = "direction";
    public static final String STATUS = "status";
    public static final String EXTERNAL_ID = "external_id";
    public static final String PARENT_REQUEST = "parent_request";
    public static final String REFERENCE_TYPE = "reference_type";
    public static final String REFERENCE_ID = "reference_id";

    public static final String OUTBOUND = "Outbound";
    public static final String INBOUND = "Inbound";

    public static final String PENDING = "Pending";
    public static final String COMPLETED = "Completed";
    public static final String FAILED = "Failed";
    public static final String CANCELLED = "Cancelled";

    /** A call this site makes to {@code service}. */
    public static IntegrationRequest outbound(String service, String action) {
        return start(OUTBOUND, service, action);
    }

    /** A call {@code service} makes to this site, such as a webhook. */
    public static IntegrationRequest inbound(String service, String action) {
        return start(INBOUND, service, action);
    }

    private static IntegrationRequest start(String direction, String service, String action) {
        IntegrationRequest request = new IntegrationRequest();
        request.setDirection(direction);
        request.setServiceName(service);
        request.setAction(action);
        request.setStatus(PENDING);
        return request;
    }

    /** The record this call is about. */
    public IntegrationRequest about(BaobabDocument record) {
        return about(record.getResourceType() != null ? record.getResourceType() : record.getClass().getSimpleName(), String.valueOf(record.getId()));
    }

    /** The record this call is about, by document type and id. */
    public IntegrationRequest about(String documentType, String recordId) {
        setReferenceType(documentType);
        setReferenceId(recordId);
        return this;
    }

    /** What was sent or received: a string as it is, anything else as JSON. Leave secrets out. */
    public IntegrationRequest request(Object body) {
        setRequest(text(body));
        return this;
    }

    /** The other system's id for this call or its result, to find it again when they call back. */
    public IntegrationRequest externalId(String externalId) {
        setExternalId(externalId);
        return this;
    }

    /** Method and path, such as {@code POST /v1/receipts}. A query string is dropped, as it often holds keys. */
    public IntegrationRequest endpoint(String endpoint) {
        setEndpoint(endpoint);
        return this;
    }

    /** The request this one follows, such as the call a webhook answers. */
    public IntegrationRequest parent(String parentRequestId) {
        setParentRequest(parentRequestId);
        return this;
    }

    /** Status to save with, when it is already known (an inbound call handled in one go). */
    public IntegrationRequest status(String status) {
        setStatus(status);
        return this;
    }

    public static String text(Object body) {
        if (body == null) return null;
        return body instanceof CharSequence chars ? chars.toString() : BaobabJsonUtils.toJson(body);
    }
}
