package com.baobab.server.api;

import com.baobab.core.document.BaobabDocument;
import com.baobab.core.persistence.FilterCriterion;
import com.baobab.core.service.BaobabFinalDocuments;
import com.baobab.core.service.DocumentService;
import com.baobab.core.utils.BaobabJsonUtils;
import java.util.List;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * Submit, cancel and amend over REST, for document types with {@code "submittable": true}. Each needs the action of
 * the same name on the record and answers with the record as it now is (for amend, the new draft).
 *
 * <pre>
 * POST /api/document/Timesheet/TS-0042/submit
 * POST /api/document/Timesheet/TS-0042/cancel   {"reason": "Hours were wrong"}
 * POST /api/document/Timesheet/TS-0042/amend    -> 201, the draft TS-0042-1
 * </pre>
 */
@RestController
@RequestMapping({ "/api/document", "/api/resource" })
public class FinalDocumentController {

    private final BaobabFinalDocuments steps;
    private final DocumentService<BaobabDocument> documents;
    private final BaobabDocumentResponseFormatter formatter;
    private final AuthorizedDocumentWriter writer;
    private final BaobabListFilters listFilters;

    public FinalDocumentController(BaobabFinalDocuments steps, DocumentService<BaobabDocument> documents,
                                   BaobabDocumentResponseFormatter formatter, AuthorizedDocumentWriter writer,
                                   BaobabListFilters listFilters) {
        this.steps = steps;
        this.documents = documents;
        this.formatter = formatter;
        this.writer = writer;
        this.listFilters = listFilters;
    }

    /**
     * Submits every draft the filters match, in the background: {@code {"filters": [["week","=","2026-W52"]]}}, the
     * list's filter format. Returns the background job; each record is checked and saved on its own.
     */
    @PostMapping("/{documentType}/submit-all")
    @PreAuthorize("hasPermission(#documentType, 'READ_RECORDS')")
    public ResponseEntity<Map<String, Object>> submitAll(@PathVariable String documentType,
                                                         @RequestBody(required = false) Map<String, Object> body) {
        writer.requireClientMutation(documentType);
        return ResponseEntity.accepted().body(Map.of("job", steps.submitAll(documentType, filters(documentType, body))));
    }

    /** Cancels every submitted record the filters match, with one {@code reason}, in the background. */
    @PostMapping("/{documentType}/cancel-all")
    @PreAuthorize("hasPermission(#documentType, 'READ_RECORDS')")
    public ResponseEntity<Map<String, Object>> cancelAll(@PathVariable String documentType,
                                                         @RequestBody(required = false) Map<String, Object> body) {
        writer.requireClientMutation(documentType);
        Object reason = body == null ? null : body.get("reason");
        return ResponseEntity.accepted().body(Map.of("job",
                steps.cancelAll(documentType, filters(documentType, body), reason == null ? null : reason.toString())));
    }

    private List<FilterCriterion> filters(String documentType, Map<String, Object> body) {
        Object filters = body == null ? null : body.get("filters");
        String json = filters == null ? "[]" : filters instanceof String text ? text : BaobabJsonUtils.toJson(filters);
        return listFilters.parse(documentType, json);
    }

    @PostMapping("/{documentType}/{name}/submit")
    @PreAuthorize("hasPermission(#documentType, 'READ_RECORDS')")
    public ResponseEntity<Map<String, Object>> submit(@PathVariable String documentType, @PathVariable String name) {
        writer.requireClientMutation(documentType);
        return ResponseEntity.ok(payload(documentType, steps.submit(documentType, name)));
    }

    @PostMapping("/{documentType}/{name}/cancel")
    @PreAuthorize("hasPermission(#documentType, 'READ_RECORDS')")
    public ResponseEntity<Map<String, Object>> cancel(@PathVariable String documentType, @PathVariable String name,
                                                      @RequestBody(required = false) Map<String, Object> body) {
        writer.requireClientMutation(documentType);
        Object reason = body == null ? null : body.get("reason");
        return ResponseEntity.ok(payload(documentType, steps.cancel(documentType, name, reason == null ? null : reason.toString())));
    }

    @PostMapping("/{documentType}/{name}/amend")
    @PreAuthorize("hasPermission(#documentType, 'READ_RECORDS')")
    public ResponseEntity<Map<String, Object>> amend(@PathVariable String documentType, @PathVariable String name) {
        writer.requireClientMutation(documentType);
        return ResponseEntity.status(201).body(payload(documentType, steps.amend(documentType, name)));
    }

    private Map<String, Object> payload(String documentType, BaobabDocument record) {
        return formatter.format(documentType, documents.toDocumentMap(documentType, record));
    }
}
