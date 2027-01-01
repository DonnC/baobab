package com.baobab.server.workflow;

import com.baobab.core.exception.BaobabWorkflowException;
import com.baobab.core.document.Stage;
import com.baobab.core.workflow.BaobabWorkflows;
import java.util.LinkedHashMap;
import java.util.Locale;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;

import com.baobab.core.utils.BaobabJsonUtils;
import org.springframework.security.access.prepost.PreAuthorize;

import java.util.List;
import java.util.Map;

/** Workflows over REST, as the signed-in user. The same service Desk, portals and app code use. */
@RestController
@RequestMapping("/api/workflow")
class WorkflowController {
    private final BaobabWorkflows workflows;
    private final WorkflowCatalog catalog;

    WorkflowController(BaobabWorkflows workflows, WorkflowCatalog catalog) {
        this.workflows = workflows;
        this.catalog = catalog;
    }

    /** {@code to}: the person, by email, a Reassign gives the step to; {@code group}: which group they count toward. */
    record ActRequest(String action, String reason, String expected_step, String to, Integer group) {}

    /** {@code steps} maps each name to the step the caller saw (from /pending); {@code names} alone acts on whatever step is current. */
    record BulkRequest(String document_type, List<String> names, Map<String, String> steps, String action, String reason) {}

    /** Where the record is and the actions the caller may take; 204 when it has no workflow. */
    @GetMapping("/{documentType}/{name}")
    ResponseEntity<BaobabWorkflows.Status> status(@PathVariable String documentType, @PathVariable String name) {
        return workflows.status(documentType, name).map(ResponseEntity::ok).orElseGet(() -> ResponseEntity.noContent().build());
    }

    /**
     * Where the record stands in the framework's words ({@code progress}: none, draft, in_review, returned, approved,
     * rejected, done; plus {@code docstatus} for final documents). Also answers for documents without a workflow.
     */
    @GetMapping("/{documentType}/{name}/stage")
    Stage stage(@PathVariable String documentType, @PathVariable String name) {
        return workflows.stage(documentType, name);
    }

    @PostMapping("/{documentType}/{name}/actions")
    BaobabWorkflows.Result act(@PathVariable String documentType, @PathVariable String name, @RequestBody ActRequest request,
            @RequestHeader(value = "Idempotency-Key", required = false) String key) {
        return workflows.act(documentType, name, request.action(), new BaobabWorkflows.Act(request.reason(), request.expected_step(), key, request.to(), request.group()));
    }

    /** People the caller may give the waiting step to, for Desk's Reassign picker; {@code q} searches name or email. */
    @GetMapping("/{documentType}/{name}/reassign-to")
    Map<String, Object> reassignTo(@PathVariable String documentType, @PathVariable String name, @RequestParam(defaultValue = "") String q) {
        return Map.of("items", workflows.reassignChoices(documentType, name, q).stream()
                .map(person -> Map.of("id", person.email(), "title", person.name(), "description", person.email())).toList());
    }

    @GetMapping("/{documentType}/{name}/journey")
    BaobabWorkflows.Journey journey(@PathVariable String documentType, @PathVariable String name, @RequestParam(defaultValue = "0") int page) {
        return workflows.journey(documentType, name, page);
    }

    @PostMapping("/{documentType}/preview")
    BaobabWorkflows.Route preview(@PathVariable String documentType, @RequestBody(required = false) Map<String, Object> values) {
        return workflows.preview(documentType, values == null ? Map.of() : values);
    }

    @GetMapping("/pending")
    List<BaobabWorkflows.Task> pending(@RequestParam(required = false) String document, @RequestParam(defaultValue = "false") boolean overdue,
            @RequestParam(defaultValue = "50") int limit, @RequestParam(defaultValue = "0") int offset,
            @RequestParam(required = false) String state, @RequestParam(required = false) String q) {
        return workflows.pending(new BaobabWorkflows.Pending(document, overdue, limit, offset, state, q));
    }

    /** Open requests for people who manage workflows: {@code problem} is all, held, overdue, with_maker or no_approver. */
    @GetMapping("/requests")
    List<BaobabWorkflows.Request> requests(@RequestParam(required = false) String document, @RequestParam(defaultValue = "all") String problem,
            @RequestParam(defaultValue = "50") int limit, @RequestParam(defaultValue = "0") int offset) {
        BaobabWorkflows.Problem which;
        try {
            which = BaobabWorkflows.Problem.valueOf(problem.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException wrong) {
            throw new BaobabWorkflowException(BaobabWorkflowException.Reason.CHECK_FAILED,
                    "problem is all, held, overdue, with_maker or no_approver.");
        }
        return workflows.requests(new BaobabWorkflows.Requests(document, which, limit, offset));
    }

    @GetMapping("/decided")
    List<BaobabWorkflows.Done> decided(@RequestParam(defaultValue = "20") int limit, @RequestParam(defaultValue = "0") int offset) {
        return workflows.decided(limit, offset);
    }

    @GetMapping("/pending/count")
    BaobabWorkflows.Count pendingCount() {
        return workflows.pendingCount();
    }

    @PostMapping("/actions")
    List<BaobabWorkflows.Result> actMany(@RequestBody BulkRequest request, @RequestHeader(value = "Idempotency-Key", required = false) String key) {
        Map<String, String> each = new LinkedHashMap<>();
        if (request.names() != null) request.names().forEach(name -> each.put(name, null));
        if (request.steps() != null) each.putAll(request.steps());
        return workflows.actMany(request.document_type(), each, request.action(), new BaobabWorkflows.Act(request.reason(), null, key));
    }

    /** The published workflow of a document type, for anyone who may read the document. */
    @GetMapping("/definitions/{documentType}")
    @PreAuthorize("hasPermission(#documentType, 'READ')")
    ResponseEntity<JsonNode> definition(@PathVariable String documentType) {
        return catalog.source(documentType).map(json -> ResponseEntity.ok(BaobabJsonUtils.fromJson(json, JsonNode.class)))
                .orElseGet(() -> ResponseEntity.notFound().build());
    }

    @PostMapping("/definitions/validate")
    Map<String, Object> validate(@RequestBody JsonNode file) {
        List<String> problems = workflows.validate(file);
        return Map.of("valid", problems.isEmpty(), "problems", problems);
    }
}
