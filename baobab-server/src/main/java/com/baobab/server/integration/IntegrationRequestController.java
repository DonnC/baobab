package com.baobab.server.integration;

import com.baobab.core.document.IntegrationRequest;
import com.baobab.core.exception.BaobabNotFoundException;
import com.baobab.core.integration.BaobabIntegrationRequests;
import com.baobab.core.persistence.FilterCriterion;
import com.baobab.core.exception.BaobabPermissionDeniedException;
import com.baobab.core.security.BaobabRecordAccess;
import com.baobab.core.security.BaobabSecurityService;
import com.baobab.core.service.IntegrationRequestService;
import com.baobab.core.utils.BaobabConstants;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * Integration Request records over REST, as {@link BaobabIntegrationRequests} offers them to Java: save, update, read
 * one, and find a page. The caller's permissions on Integration Request apply, with their record limits on reads.
 */
@RestController
@RequestMapping("/api/integration-requests")
@PreAuthorize("isAuthenticated()")
public class IntegrationRequestController {
    private static final String TYPE = BaobabConstants.Resources.INTEGRATION_REQUEST;
    private final BaobabIntegrationRequests requests;
    private final IntegrationRequestService stored;
    private final BaobabRecordAccess access;
    private final BaobabSecurityService security;

    public IntegrationRequestController(BaobabIntegrationRequests requests, IntegrationRequestService stored,
            BaobabRecordAccess access, BaobabSecurityService security) {
        this.requests = requests;
        this.stored = stored;
        this.access = access;
        this.security = security;
    }

    /** What a new request holds. {@code request} and {@code response} may be text or JSON. */
    public record NewRequest(String direction, String service, String action, String status, String externalId,
            String endpoint, String parentRequest, String referenceType, String referenceId, Object request,
            Object response, Integer httpStatus, String error) {}

    /** How a saved request ended; empty values stay as they were. */
    public record Outcome(String status, Integer httpStatus, Object response, String error) {}

    /** One row of a list: everything but the request, response and error text, which {@code GET /{name}} gives. */
    public record Summary(String name, String service, String action, String direction, String status, Integer httpStatus,
            String externalId, String referenceType, String referenceId, String parentRequest, boolean truncated,
            Instant createdAt) {
        static Summary of(IntegrationRequest request) {
            return new Summary(request.getName(), request.getServiceName(), request.getAction(), request.getDirection(),
                    request.getStatus(), request.getHttpStatus(), request.getExternalId(), request.getReferenceType(),
                    request.getReferenceId(), request.getParentRequest(), Boolean.TRUE.equals(request.getTruncated()),
                    request.getCreatedAt());
        }
    }

    public record SummaryPage(List<Summary> requests, String next) {}

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public IntegrationRequest save(@RequestBody NewRequest body) {
        require("CREATE");
        IntegrationRequest request = IntegrationRequest.INBOUND.equals(body.direction())
                ? IntegrationRequest.inbound(body.service(), body.action())
                : IntegrationRequest.outbound(body.service(), body.action());
        if (body.status() != null) request.status(body.status());
        if (body.referenceType() != null || body.referenceId() != null) request.about(body.referenceType(), body.referenceId());
        request.externalId(body.externalId()).endpoint(body.endpoint()).parent(body.parentRequest()).request(body.request());
        request.setResponse(IntegrationRequest.text(body.response()));
        request.setHttpStatus(body.httpStatus());
        request.setError(body.error());
        return requests.save(request);
    }

    @PatchMapping("/{name}")
    public IntegrationRequest update(@PathVariable String name, @RequestBody Outcome outcome) {
        require("WRITE");
        readable(name);
        return requests.update(name, outcome.status(), outcome.httpStatus(), outcome.response(), outcome.error());
    }

    @GetMapping("/{name}")
    public IntegrationRequest get(@PathVariable String name) {
        return readable(name);
    }

    /** Newest first, filtered on any of service, action, direction, status, external_id, reference_type, reference_id, parent_request. */
    @GetMapping
    public SummaryPage find(@RequestParam Map<String, String> query) {
        Map<String, String> equals = new HashMap<>(query);
        String after = equals.remove("after");
        String size = equals.remove("size");
        if (equals.containsKey("service")) equals.put(IntegrationRequest.SERVICE, equals.remove("service"));
        if (!access.canReach(TYPE, BaobabRecordAccess.READ)) require(BaobabRecordAccess.READ);
        List<FilterCriterion> filters = BaobabIntegrationRequests.filters(equals);
        filters.addAll(access.conditions(TYPE, BaobabRecordAccess.READ, filters));
        var page = requests.find(filters, after, size == null ? 50 : parse(size));
        return new SummaryPage(page.records().stream().map(Summary::of).toList(), page.next());
    }

    private IntegrationRequest readable(String name) {
        if (!access.canReach(TYPE, BaobabRecordAccess.READ)) require(BaobabRecordAccess.READ);
        return stored.getDocument(TYPE, name).filter(found -> access.within(TYPE, BaobabRecordAccess.READ, found))
                .orElseThrow(() -> new BaobabNotFoundException(TYPE, name));
    }

    private void require(String action) {
        if (!security.hasDocumentPermission(TYPE, action)) {
            throw new BaobabPermissionDeniedException("Not permitted to " + action.toLowerCase(Locale.ROOT) + " " + TYPE);
        }
    }

    private static int parse(String size) {
        try {
            return Integer.parseInt(size);
        } catch (NumberFormatException wrong) {
            return 50;
        }
    }
}
