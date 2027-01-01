package com.baobab.server.api;

import com.baobab.core.document.BaobabDocument;
import com.baobab.core.exception.BaobabNotFoundException;
import com.baobab.core.exception.BaobabValidationException;
import com.baobab.core.persistence.ListCursor;
import com.baobab.core.security.BaobabLinkedValues;
import com.baobab.core.utils.BaobabConstants;
import com.baobab.core.service.DocumentService;
import com.baobab.core.persistence.FilterCriterion;
import com.baobab.core.persistence.ListOrder;
import com.baobab.server.audit.DocumentViews;
import com.baobab.server.files.BaobabFileService;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.Optional;
import java.util.OptionalLong;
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
    private static final Set<String> LIST_PARAMETERS = Set.of("filters", "limit", "offset", "after", "order_by", "order", "fields",
            "search", "search_in", "count");
    private final DocumentService<BaobabDocument> documentService;
    private final BaobabFileService fileService;
    private final BaobabDocumentResponseFormatter responseFormatter;
    private final BaobabListFilters listFilters;
    private final AuthorizedDocumentWriter writer;
    private final DocumentListProjection projection;
    private final DocumentViews views;
    private final BaobabLinkedValues linkedValues;

    public BaobabDocumentController(
            DocumentService<BaobabDocument> documentService,
            BaobabFileService fileService,
            BaobabDocumentResponseFormatter responseFormatter,
            BaobabListFilters listFilters, AuthorizedDocumentWriter writer, DocumentListProjection projection,
            DocumentViews views, BaobabLinkedValues linkedValues) {
        this.linkedValues = linkedValues;
        this.views = views;
        this.projection = projection;
        this.writer = writer;
        this.listFilters = listFilters;
        this.documentService = documentService;
        this.fileService = fileService;
        this.responseFormatter = responseFormatter;
    }

    /** The number of records matching a list request's filters, across all pages. */
    public static final String TOTAL_COUNT_HEADER = "X-Total-Count";
    /** Set to {@code true} when more records match than {@link #TOTAL_COUNT_CAP}; the total then reads the cap. */
    public static final String TOTAL_MORE_HEADER = "X-Total-Count-More";
    /** On a full page: pass it back as {@code after} for the next page (see ListCursor). */
    public static final String NEXT_CURSOR_HEADER = "X-Next-Cursor";
    /** Lists count matching records up to this many, so a count never reads a whole large table. */
    public static final int TOTAL_COUNT_CAP = 1000;

    @GetMapping("/{documentType}")
    @PreAuthorize("hasPermission(#documentType, 'READ_RECORDS')")
    public ResponseEntity<List<?>> getList(@PathVariable String documentType,
            @RequestParam(required = false) String filters,
            @RequestParam(required = false) String fields,
            @RequestParam Map<String, String> queryParams,
            @RequestParam(defaultValue = "20") int limit,
            @RequestParam(defaultValue = "0") int offset,
            @RequestParam(name = "order_by", required = false) String orderBy,
            @RequestParam(required = false) String order,
            @RequestParam(required = false) String search,
            @RequestParam(name = "search_in", required = false) String searchIn,
            @RequestParam(defaultValue = "true") boolean count,
            @RequestParam(required = false) String after) {
        return withTenant(documentType, "read", () -> {
            List<FilterCriterion> filterCriteria = new ArrayList<>(listFilters.parse(documentType, filters));
            queryParams.forEach((key, value) -> {
                if (value == null || value.isBlank() || LIST_PARAMETERS.contains(key)) {
                    return;
                }
                filterCriteria.add(listFilters.equalTo(documentType, key, value));
            });
            if (search != null && !search.isBlank()) {
                filterCriteria.add(listFilters.search(documentType, search, searchIn));
            }
            ListOrder listOrder = listFilters.order(documentType, orderBy, order);
            filterCriteria.addAll(writer.conditions(documentType, filterCriteria));
            // A cursor page starts right after the last row of the page before (X-Next-Cursor) through the order's index,
            // so a deep page costs about what an early one does; an offset reads and skips every row before it. The count
            // ignores where the page starts.
            boolean cursor = after != null && !after.isBlank();
            int pageSize = Math.min(limit, MAX_LIST_LIMIT);
            int pageOffset = cursor ? 0 : offset;
            String projected = fields == null ? null : withCursorFields(fields, listOrder);
            List<?> documents = ListCursor.page(filterCriteria, listOrder, cursor ? after : null, pageSize,
                    (conditions, rows) -> fields == null
                            ? new ArrayList<Object>(documentService.getList(documentType, conditions, listOrder, rows, pageOffset))
                            : new ArrayList<Object>(projection.read(documentType, projected, conditions, listOrder, rows, pageOffset)));
            // Same filters and record scopes as the page, so the total never reveals records out of reach.
            OptionalLong total = count ? documentService.countUpTo(documentType, filterCriteria, TOTAL_COUNT_CAP + 1)
                    : OptionalLong.empty();
            ResponseEntity.BodyBuilder response = ResponseEntity.ok();
            if (pageSize > 0 && documents.size() == pageSize) {
                Object last = documents.get(documents.size() - 1);
                @SuppressWarnings("unchecked")
                String next = last instanceof BaobabDocument document ? ListCursor.after(listOrder, document)
                        : last instanceof Map<?, ?> row ? ListCursor.after(listOrder, (Map<String, ?>) row) : null;
                if (next != null) response.header(NEXT_CURSOR_HEADER, next);
            }
            if (total.isPresent()) {
                boolean more = total.getAsLong() > TOTAL_COUNT_CAP;
                response.header(TOTAL_COUNT_HEADER, Long.toString(Math.min(total.getAsLong(), TOTAL_COUNT_CAP)));
                if (more) {
                    response.header(TOTAL_MORE_HEADER, "true");
                }
            }
            return response.body(documents.stream()
                    .map(document -> fields == null ? toResponsePayload(documentType, (BaobabDocument) document) : document)
                    .toList());
        });
    }

    @GetMapping("/{documentType}/{name}")
    @PreAuthorize("hasPermission(#documentType, 'READ_RECORDS')")
    public ResponseEntity<?> getDocument(@PathVariable String documentType, @PathVariable String name) {
        return withTenant(documentType, "read", () -> {
            Optional<BaobabDocument> found = findInScope(documentType, name);
            if (found.isEmpty() && documentType.equals(name) && writer.isSingle(documentType)) {
                // Not saved yet: the defaults, which the first save stores.
                return ResponseEntity.ok(toResponsePayload(documentType, documentService.getSingle(documentType)));
            }
            found.ifPresent(document -> views.opened(documentType, document));
            return found
                    .map(document -> ResponseEntity.ok(toResponsePayload(documentType, document)))
                    .orElseThrow(() -> new BaobabNotFoundException(documentType, name));
        });
    }

    /**
     * Fields of the records this record links to, named as Fill From names them: {@code ?paths=project.client,project.owner}.
     * Up to 50 paths, each following up to 3 Links. Values come as the caller may read them; a path that reaches nothing is left out.
     */
    @GetMapping("/{documentType}/{name}/linked")
    @PreAuthorize("hasPermission(#documentType, 'READ_RECORDS')")
    public ResponseEntity<?> linked(@PathVariable String documentType, @PathVariable String name, @RequestParam String paths) {
        return withTenant(documentType, "read", () -> {
            List<String> wanted = Arrays.stream(paths.split(",")).map(String::strip).filter(path -> !path.isEmpty()).toList();
            BaobabDocument record = findInScope(documentType, name)
                    .orElseThrow(() -> new BaobabNotFoundException(documentType, name));
            return ResponseEntity.ok(linkedValues.values(documentType, record, wanted));
        });
    }

    @PostMapping("/{documentType}")
    @PreAuthorize("hasPermission(#documentType, 'CREATE')")
    public ResponseEntity<?> insert(@PathVariable String documentType, @RequestBody Map<String, Object> data) {
        return withTenant(documentType, "create", () -> {
            refusePassword(documentType, data);
            String attachmentDraftId = readAttachmentDraftId(data);
            BaobabDocument saved = writer.write(documentType, null, data, attachmentDraftId);
            rebindAttachments(documentType, attachmentDraftId, saved);
            return ResponseEntity.status(HttpStatus.CREATED).body(toResponsePayload(documentType, saved));
        });
    }

    @PutMapping("/{documentType}/{name}")
    @PreAuthorize("hasPermission(#documentType, 'WRITE_RECORDS')")
    public ResponseEntity<?> save(@PathVariable String documentType, @PathVariable String name,
            @RequestBody Map<String, Object> data) {
        return withTenant(documentType, "write", () -> {
            refusePassword(documentType, data);
            String attachmentDraftId = readAttachmentDraftId(data);
            BaobabDocument saved = writer.write(documentType, name, data, attachmentDraftId);
            rebindAttachments(documentType, attachmentDraftId, saved);
            return ResponseEntity.ok(toResponsePayload(documentType, saved));
        });
    }

    /** A User record holds no password, so one sent with it would be dropped and sign-in would then fail without saying why. */
    private static void refusePassword(String documentType, Map<String, Object> data) {
        if (BaobabConstants.Resources.USER.equals(documentType) && data != null && (data.containsKey("password") || data.containsKey("new_password"))) {
            throw new BaobabValidationException("A User record doesn't hold a password. Save the user, then set it with "
                    + "PUT /api/auth/users/{email}/password ({\"password\": \"...\"}), or with the key button (Set password) on the user's form in Desk.");
        }
    }

    @DeleteMapping("/{documentType}/{name}")
    @PreAuthorize("hasPermission(#documentType, 'DELETE')")
    public ResponseEntity<Void> delete(@PathVariable String documentType, @PathVariable String name) {
        return withTenant(documentType, "delete", () -> {
            writer.require(documentType, "DELETE");
            BaobabDocument doc = writer.requireDirect(documentType, name);
            writer.requireClientScriptEditable(documentType, doc);
            documentService.delete(doc);
            return ResponseEntity.noContent().build();
        });
    }

    @PostMapping("/{documentType}/{name}/method/{method}")
    @PreAuthorize("hasPermission(#documentType, 'READ_RECORDS')")
    public ResponseEntity<?> callMethod(@PathVariable String documentType,
            @PathVariable String name,
            @PathVariable String method,
            @RequestBody(required = false) Map<String, Object> args) {
        return withTenant(documentType, "write", () -> {
            writer.requireClientMutation(documentType);
            // The method names the action it needs (write by default, or its own, such as approve): from a role, or a
            // relation to this record that allows it now.
            BaobabDocument doc = writer.requireAction(documentType, name, documentService.requiredMethodPermission(documentType, method));
            Object result = documentService.callWhitelistedMethod(method, doc, args != null ? args : Map.of());
            return ResponseEntity.ok(result);
        });
    }

    /** A record the user's scope excludes is treated as missing, so its existence is not revealed. */
    private Optional<BaobabDocument> findInScope(String documentType, String name) {
        return writer.find(documentType, name);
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

    /** The requested fields plus what a cursor needs from the last row (id, modified_at, created_at, the sort field). */
    private static String withCursorFields(String fields, ListOrder order) {
        LinkedHashSet<String> all = new LinkedHashSet<>();
        for (String field : fields.split(",", -1)) {
            // An empty or repeated field is the caller's mistake: left as sent, so the projection check refuses it.
            if (field.isBlank() || !all.add(field.trim())) return fields;
        }
        all.addAll(ListCursor.fieldsNeeded(order));
        return String.join(",", all);
    }
}
