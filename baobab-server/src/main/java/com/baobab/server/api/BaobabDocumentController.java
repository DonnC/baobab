package com.baobab.server.api;

import com.baobab.core.security.BaobabFieldPolicies;
import com.baobab.core.security.BaobabRecordScopes;
import com.baobab.core.exception.BaobabPermissionDeniedException;
import com.baobab.core.document.BaobabDocument;
import com.baobab.core.document.GenericDocument;
import com.baobab.core.exception.BaobabConflictException;
import com.baobab.core.exception.BaobabNotFoundException;
import com.baobab.core.exception.BaobabValidationException;
import com.baobab.core.service.DocumentService;
import com.baobab.core.persistence.FilterCriterion;
import com.baobab.core.persistence.ListOrder;
import com.baobab.core.utils.BaobabConstants;
import com.baobab.server.files.BaobabFileService;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.*;
import java.util.function.Supplier;

/**
 * Generic zero-boilerplate document API for metadata-defined Baobab documents.
 */
@RestController
@RequestMapping({ "/api/document", "/api/resource" })
public class BaobabDocumentController {

    static final int MAX_LIST_LIMIT = 1000;
    /** List request parameters that are not field filters. */
    private static final Set<String> LIST_PARAMETERS = Set.of("filters", "limit", "offset", "order_by", "order");
    private static final Set<String> CREATE_SERVER_OWNED = Set.of(
            BaobabConstants.FIELD_TENANT_ID,
            BaobabConstants.FIELD_OWNER,
            BaobabConstants.FIELD_CREATED_BY,
            BaobabConstants.FIELD_CREATED_AT,
            BaobabConstants.FIELD_MODIFIED_BY,
            BaobabConstants.FIELD_MODIFIED_AT,
            BaobabConstants.FIELD_VERSION);
    private static final Set<String> UPDATE_SERVER_OWNED = union(CREATE_SERVER_OWNED,
            Set.of(BaobabConstants.FIELD_ID, BaobabConstants.FIELD_NAME));

    private final DocumentService<BaobabDocument> documentService;
    private final BaobabFileService fileService;
    private final BaobabDocumentPayloadNormalizer payloadNormalizer;
    private final BaobabDocumentResponseFormatter responseFormatter;
    private final BaobabFieldPolicies fieldPolicies;
    private final BaobabRecordScopes recordScopes;
    private final org.springframework.transaction.support.TransactionTemplate transactions;
    private final BaobabListFilters listFilters;

    public BaobabDocumentController(
            DocumentService<BaobabDocument> documentService,
            BaobabFileService fileService,
            BaobabDocumentPayloadNormalizer payloadNormalizer,
            BaobabDocumentResponseFormatter responseFormatter,
            BaobabFieldPolicies fieldPolicies,
            BaobabRecordScopes recordScopes,
            org.springframework.transaction.PlatformTransactionManager transactionManager,
            BaobabListFilters listFilters) {
        this.listFilters = listFilters;
        this.transactions = new org.springframework.transaction.support.TransactionTemplate(transactionManager);
        this.documentService = documentService;
        this.fileService = fileService;
        this.payloadNormalizer = payloadNormalizer;
        this.responseFormatter = responseFormatter;
        this.fieldPolicies = fieldPolicies;
        this.recordScopes = recordScopes;
    }

    /** The number of records matching a list request's filters, across all pages. */
    public static final String TOTAL_COUNT_HEADER = "X-Total-Count";

    @GetMapping("/{documentType}")
    @PreAuthorize("hasPermission(#documentType, 'READ')")
    public ResponseEntity<List<?>> getList(@PathVariable String documentType,
            @RequestParam(required = false) String filters,
            @RequestParam Map<String, String> queryParams,
            @RequestParam(defaultValue = "20") int limit,
            @RequestParam(defaultValue = "0") int offset,
            @RequestParam(name = "order_by", required = false) String orderBy,
            @RequestParam(required = false) String order) {
        return withTenant(documentType, "read", () -> {
            List<FilterCriterion> filterCriteria = new ArrayList<>(listFilters.parse(documentType, filters));
            queryParams.forEach((key, value) -> {
                if (value == null || value.isBlank() || LIST_PARAMETERS.contains(key)) {
                    return;
                }
                filterCriteria.add(listFilters.equalTo(documentType, key, value));
            });
            ListOrder listOrder = listFilters.order(documentType, orderBy, order);
            filterCriteria.addAll(recordScopes.conditions(documentType));
            List<?> documents = documentService.getList(
                    documentType, filterCriteria, listOrder, Math.min(limit, MAX_LIST_LIMIT), offset);
            // Same filters and record scopes as the page, so the total never reveals records out of reach.
            java.util.OptionalLong total = documentService.count(documentType, filterCriteria);
            ResponseEntity.BodyBuilder response = ResponseEntity.ok();
            if (total.isPresent()) {
                response.header(TOTAL_COUNT_HEADER, Long.toString(total.getAsLong()));
            }
            return response.body(documents.stream()
                    .map(document -> toResponsePayload(documentType, (BaobabDocument) document))
                    .toList());
        });
    }

    @GetMapping("/{documentType}/{name}")
    @PreAuthorize("hasPermission(#documentType, 'READ')")
    public ResponseEntity<?> getDocument(@PathVariable String documentType, @PathVariable String name) {
        return withTenant(documentType, "read", () -> {
            return findInScope(documentType, name)
                    .map(document -> ResponseEntity.ok(toResponsePayload(documentType, document)))
                    .orElse(ResponseEntity.notFound().build());
        });
    }

    @PostMapping("/{documentType}")
    @PreAuthorize("hasPermission(#documentType, 'CREATE')")
    public ResponseEntity<?> insert(@PathVariable String documentType, @RequestBody Map<String, Object> data) {
        return withTenant(documentType, "create", () -> {
            String attachmentDraftId = readAttachmentDraftId(data);
            Map<String, Object> normalizedPayload = payloadNormalizer.normalize(
                    documentType, withoutServerOwnedFields(data, union(CREATE_SERVER_OWNED, fieldPolicies.protectedFields(documentType))), null, attachmentDraftId);
            GenericDocument doc = new GenericDocument();
            doc.setResourceType(documentType);
            documentService.hydrateDocument(documentType, doc, normalizedPayload);
            BaobabDocument saved = savedInScope(documentType, () -> documentService.insert(documentType, doc));
            rebindAttachments(documentType, attachmentDraftId, saved);
            return ResponseEntity.status(HttpStatus.CREATED).body(toResponsePayload(documentType, saved));
        });
    }

    @PutMapping("/{documentType}/{name}")
    @PreAuthorize("hasPermission(#documentType, 'WRITE')")
    public ResponseEntity<?> save(@PathVariable String documentType, @PathVariable String name,
            @RequestBody Map<String, Object> data) {
        return withTenant(documentType, "write", () -> {
            String attachmentDraftId = readAttachmentDraftId(data);
            BaobabDocument doc = findInScope(documentType, name)
                    .orElseThrow(() -> new BaobabNotFoundException(documentType, name));
            requireCurrentVersion(documentType, doc, data);
            Map<String, Object> normalizedPayload = payloadNormalizer.normalize(
                    documentType, withoutServerOwnedFields(data, union(UPDATE_SERVER_OWNED, fieldPolicies.protectedFields(documentType))), doc.getId(), attachmentDraftId);
            documentService.hydrateDocument(documentType, doc, normalizedPayload);
            BaobabDocument saved = savedInScope(documentType, () -> documentService.save(doc));
            rebindAttachments(documentType, attachmentDraftId, saved);
            return ResponseEntity.ok(toResponsePayload(documentType, saved));
        });
    }

    @DeleteMapping("/{documentType}/{name}")
    @PreAuthorize("hasPermission(#documentType, 'DELETE')")
    public ResponseEntity<Void> delete(@PathVariable String documentType, @PathVariable String name) {
        return withTenant(documentType, "delete", () -> {
            BaobabDocument doc = findInScope(documentType, name)
                    .orElseThrow(() -> new BaobabNotFoundException(documentType, name));
            documentService.delete(doc);
            return ResponseEntity.noContent().build();
        });
    }

    @PostMapping("/{documentType}/{name}/method/{method}")
    @PreAuthorize("hasPermission(#documentType, 'READ')")
    public ResponseEntity<?> callMethod(@PathVariable String documentType,
            @PathVariable String name,
            @PathVariable String method,
            @RequestBody(required = false) Map<String, Object> args) {
        return withTenant(documentType, "write", () -> {
            BaobabDocument doc = findInScope(documentType, name)
                    .orElseThrow(() -> new BaobabNotFoundException(documentType, name));
            // The method names the action it needs (write by default, or its own, such as approve).
            com.baobab.core.Baobab.requirePermission(documentType, documentService.requiredMethodPermission(documentType, method));
            Object result = documentService.callWhitelistedMethod(method, doc, args != null ? args : Map.of());
            return ResponseEntity.ok(result);
        });
    }

    /** A record the user's scope excludes is treated as missing, so its existence is not revealed. */
    private java.util.Optional<BaobabDocument> findInScope(String documentType, String name) {
        // The key may be a name or an id (links store ids); the scope check uses the record's own name.
        java.util.Optional<BaobabDocument> found = documentService.getDocument(documentType, name);
        List<FilterCriterion> conditions = recordScopes.conditions(documentType);
        if (found.isEmpty() || conditions.isEmpty()) {
            return found;
        }
        List<FilterCriterion> lookup = new ArrayList<>(conditions);
        lookup.add(new FilterCriterion(BaobabConstants.FIELD_NAME, com.baobab.core.persistence.SqlFilterOperator.EQ, found.get().getName()));
        return documentService.getList(documentType, lookup, 1, 0).isEmpty() ? java.util.Optional.empty() : found;
    }

    /**
     * Saves, then checks the record as stored against the user's scope in the same transaction, so
     * values the server fills in (a branch taken from a linked record, say) count, and a refusal rolls back.
     */
    private BaobabDocument savedInScope(String documentType, java.util.function.Supplier<BaobabDocument> save) {
        return transactions.execute(status -> {
            BaobabDocument saved = save.get();
            requireInScope(documentType, saved);
            return saved;
        });
    }

    private void requireInScope(String documentType, BaobabDocument document) {
        List<FilterCriterion> conditions = recordScopes.conditions(documentType);
        if (!conditions.isEmpty()
                && !BaobabRecordScopes.matches(conditions, documentService.toDocumentMap(documentType, document))) {
            throw new BaobabPermissionDeniedException("This " + documentType
                    + " would be outside the records you may work with.");
        }
    }

    /** A client that sends the version it loaded is refused when someone saved the document since. */
    private void requireCurrentVersion(String documentType, BaobabDocument stored, Map<String, Object> data) {
        Object expected = data == null ? null : data.get(BaobabConstants.FIELD_VERSION);
        if (expected == null || expected.toString().isBlank()) {
            return;
        }
        long current = stored.getVersion() == null ? 0 : stored.getVersion();
        long sent;
        try {
            sent = Long.parseLong(expected.toString().trim());
        } catch (NumberFormatException exception) {
            throw new BaobabValidationException("version must be a whole number");
        }
        if (sent != current) {
            throw new BaobabConflictException(documentType + " " + stored.getName()
                    + " was changed by someone else since you loaded it. Reload it and apply your changes again.");
        }
    }

    // The server records identity, tenant, audit fields and version; a payload cannot set them.
    private static Set<String> union(Set<String> first, Set<String> second) {
        Set<String> combined = new HashSet<>(first);
        combined.addAll(second);
        return Set.copyOf(combined);
    }

    private static Map<String, Object> withoutServerOwnedFields(Map<String, Object> data, Set<String> serverOwned) {
        if (data == null) {
            return null;
        }
        Map<String, Object> accepted = new LinkedHashMap<>(data);
        accepted.keySet().removeAll(serverOwned);
        return accepted;
    }

    private <T> T withTenant(String documentType, String action, Supplier<T> operation) {
        return operation.get();
    }

    private String readAttachmentDraftId(Map<String, Object> data) {
        if (data == null) {
            return null;
        }
        Object value = data.get(BaobabConstants.FileStorage.SAVE_PAYLOAD_ATTACHMENT_DRAFT_ID);
        return value == null ? null : value.toString();
    }

    private void rebindAttachments(String documentType, String attachmentDraftId, BaobabDocument saved) {
        if (saved.getId() == null) {
            return;
        }
        fileService.rebindDraftAttachments(documentType, attachmentDraftId, saved.getId());
    }

    private Map<String, Object> toResponsePayload(String documentType, BaobabDocument document) {
        return responseFormatter.format(documentType, documentService.toDocumentMap(documentType, document));
    }
}
