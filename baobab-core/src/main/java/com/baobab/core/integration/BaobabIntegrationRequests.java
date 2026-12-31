package com.baobab.core.integration;

import com.baobab.core.document.IntegrationRequest;
import com.baobab.core.exception.BaobabValidationException;
import com.baobab.core.persistence.FilterCriterion;
import com.baobab.core.persistence.ListCursor;
import com.baobab.core.persistence.ListOrder;
import com.baobab.core.persistence.SqlFilterOperator;
import com.baobab.core.service.IntegrationRequestService;
import com.baobab.core.utils.BaobabConstants;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.springframework.stereotype.Component;

/**
 * Integration Request records: calls to or from other systems, kept for whoever wants to look at them later. Saving
 * one does nothing else: it sends nothing, waits for nothing and retries nothing. App code is trusted here, as with
 * any service; REST checks the caller's permissions.
 *
 * <pre>{@code
 * var sent = Baobab.integrationRequests().save(
 *         IntegrationRequest.outbound("fiscal", "submit-receipt").about(receipt).endpoint("POST /v1/receipts").request(body));
 * try {
 *     var answer = fiscal.post().uri("/v1/receipts").body(body).retrieve().body(Map.class);
 *     Baobab.integrationRequests().update(sent.getName(), IntegrationRequest.COMPLETED, 200, answer, null);
 * } catch (RestClientResponseException failure) {
 *     Baobab.integrationRequests().update(sent.getName(), IntegrationRequest.FAILED, failure.getStatusCode().value(),
 *             failure.getResponseBodyAsString(), failure.getMessage());
 * }
 *
 * // A webhook: keep what arrived, then find the call it answers.
 * var hook = Baobab.integrationRequests().save(IntegrationRequest.inbound("payments", "payment-confirmed")
 *         .externalId(event.reference()).request(rawBody));
 * Baobab.integrationRequests().byExternalId("payments", event.reference());
 * }</pre>
 */
@Component
public class BaobabIntegrationRequests {
    /** Fields {@link #find} filters on; each is indexed. */
    public static final Set<String> FILTERS = Set.of(IntegrationRequest.SERVICE, IntegrationRequest.ACTION,
            IntegrationRequest.DIRECTION, IntegrationRequest.STATUS, IntegrationRequest.EXTERNAL_ID,
            IntegrationRequest.REFERENCE_TYPE, IntegrationRequest.REFERENCE_ID, IntegrationRequest.PARENT_REQUEST);
    private static final String TYPE = BaobabConstants.Resources.INTEGRATION_REQUEST;

    private final IntegrationRequestService requests;

    public BaobabIntegrationRequests(IntegrationRequestService requests) {
        this.requests = requests;
    }

    /** Saves a new request and returns it with its name, such as {@code IR-20261231-000042}. */
    public IntegrationRequest save(IntegrationRequest request) {
        if (request.getId() != null) throw new BaobabValidationException("This integration request is already saved; use update.");
        request.setResourceType(TYPE);
        return requests.insert(TYPE, request);
    }

    /**
     * Records how a saved request ended. Null leaves a value as it was; {@code response} is a string as it is,
     * anything else as JSON.
     */
    public IntegrationRequest update(String name, String status, Integer httpStatus, Object response, String error) {
        IntegrationRequest request = get(name).orElseThrow(() -> new BaobabValidationException("No integration request " + name + "."));
        if (status != null) request.setStatus(status);
        if (httpStatus != null) request.setHttpStatus(httpStatus);
        if (response != null) request.setResponse(IntegrationRequest.text(response));
        if (error != null) request.setError(error);
        return requests.save(request);
    }

    /** A request by name or id. */
    public Optional<IntegrationRequest> get(String name) {
        return name == null || name.isBlank() ? Optional.empty() : requests.getDocument(TYPE, name);
    }

    /** The latest request with the other system's id for it. */
    public Optional<IntegrationRequest> byExternalId(String service, String externalId) {
        if (service == null || externalId == null) return Optional.empty();
        return find(Map.of(IntegrationRequest.SERVICE, service, IntegrationRequest.EXTERNAL_ID, externalId), null, 1)
                .records().stream().findFirst();
    }

    /**
     * A page of requests, newest first, matching {@code equals} on the fields in {@link #FILTERS}. Pass the page's
     * {@code next()} back as {@code after} for the following page; it is null on the last.
     */
    public ListCursor.Page<IntegrationRequest> find(Map<String, ?> equals, String after, int size) {
        return find(filters(equals), after, size);
    }

    /** {@link #find(Map, String, int)} with filters already built, such as a caller's record limits added. */
    public ListCursor.Page<IntegrationRequest> find(List<FilterCriterion> filters, String after, int size) {
        return requests.getPage(TYPE, filters, ListOrder.descending("created_at"), after, size);
    }

    /** {@code equals} as list filters, refusing fields outside {@link #FILTERS}. */
    public static List<FilterCriterion> filters(Map<String, ?> equals) {
        List<FilterCriterion> filters = new ArrayList<>();
        equals.forEach((field, value) -> {
            if (!FILTERS.contains(field)) {
                throw new BaobabValidationException("Integration requests can be found by " + String.join(", ", FILTERS.stream().sorted().toList())
                        + ", not " + field + ".");
            }
            if (value != null && !value.toString().isBlank()) filters.add(new FilterCriterion(field, SqlFilterOperator.EQ, value));
        });
        return filters;
    }
}
