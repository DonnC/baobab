---
name: baobab-business-logic
description: Write server-side business rules in Baobab. Use when adding validation, writing a DocumentService, using @BaobabHook or BaobabDocumentListener, exposing @BaobabMethod actions, building transactional commands, designing approvals (see baobab-workflows), or reacting to another app's documents.
---

# Baobab business logic

Mandatory rules live on the server, in the document lifecycle or an explicit command, so they hold for Desk, portals, API clients and jobs alike.

## What a save runs

1. Hydrate; prepare identity and defaults.
2. Load the previous document when needed (for tracked documents).
3. `beforeValidate`, then `BEFORE_VALIDATE` hooks.
4. `validate`.
5. `beforeSave`, then `BEFORE_SAVE` hooks.
6. Persistence adapter save.
7. `afterSave`, then `AFTER_SAVE` hooks.
8. Cache update and metric.
9. Transaction completes.
10. Async hooks are dispatched after commit.

Delete has its own `beforeDelete` / `BEFORE_DELETE`, adapter delete, `afterDelete` / `AFTER_DELETE`. Reads run no lifecycle.

## Choose where a rule goes

| Need | Use |
| --- | --- |
| A rule always true for one document | Service `validate` |
| Derived values before saving | Service `beforeValidate` or `beforeSave` |
| Structured rules kept apart from the service | `BaobabDocumentListener` |
| A reaction such as a notification | `@BaobabHook`, usually `ASYNC` |
| Watching every document type (monitoring, counting) | `@BaobabHook(resource = "*", event = AFTER_SAVE or AFTER_DELETE, mode = ASYNC)`; what it saves does not call it again |
| A named action on one record | `@BaobabMethod` in the service |
| A multi-step operation with ownership checks | A `@RestController` command calling services |
| Long or heavy work | A background job, see `baobab-background-work` |

Never enforce a rule in an async hook: it runs after commit and cannot stop the save.

## Document service

```java
package com.example.expenses.service;

import com.baobab.core.exception.BaobabValidationException;
import com.baobab.core.metadata.BResourceRegistry;
import com.baobab.core.persistence.BaobabDB;
import com.baobab.core.service.DocumentService;
import com.example.expenses.document.Expense;
import org.springframework.stereotype.Service;

@Service
public class ExpenseService extends DocumentService<Expense> {

    public ExpenseService(BaobabDB baobabDB, BResourceRegistry resourceRegistry) {
        super(baobabDB, resourceRegistry, Expense.class);
    }

    @Override
    protected void validate(Expense expense) {
        if (expense.getAmount() == null || expense.getAmount().signum() <= 0) {
            throw new BaobabValidationException("Amount must be more than zero.");
        }
    }
}
```

Protected extension points: `beforeValidate`, `validate`, `beforeSave`, `afterSave`, `beforeDelete`, `afterDelete`.

Public operations: `save(doc)`, `insert(documentType, doc)`, `delete(doc)`, `getDocument(documentType, key)`, `findById(id)`, `getList(documentType, filters, limit, offset)`.

Generic REST requests delegate to a typed service, so these run for every entry path.

Services run in `@Transactional`. Calling `this.save(...)` from the same class does not start a new Spring transaction; only calls through the bean do.

**Services never check permissions.** With request input, check first:

```java
Baobab.requirePermission("Expense", "WRITE");
```

## Workspace settings

`Baobab.settings()` returns the workspace's System Settings with server defaults filled in: `today()` (workspace time zone), `regional().date(..)`, `dateTime(..)`, `amount(..)`, `number(..)`, `security()`, `files().blocked(name)`, `notice().maintenance()`. Use `today()` rather than `LocalDate.now()` so dates follow the workspace. `BaobabSettingsProvider.of(tenantId)` reads another workspace in trusted code.

## Exceptions

`com.baobab.core.exception`:

| Exception | Response |
| --- | --- |
| `BaobabValidationException` | 400, shown to the user |
| `BaobabPermissionDeniedException` | 403 |
| `BaobabNotFoundException` | 404 |
| `BaobabConflictException` | 409 |

Throw from a synchronous stage to reject the save. A synchronous failure rolls back the database, but cannot undo an HTTP call or file write made before it.

## Document listener

For structured, document-specific rules. Implement only the stages you need: `onBeforeValidate`, `onBeforeSave`, `onAfterSave`, `onBeforeDelete`, `onAfterDelete`. Override `order()` (default 50).

```java
@Component
public class ProjectDocumentListener implements BaobabDocumentListener<Project> {

    @Override
    public void onBeforeSave(HookContext context) {
        Project project = context.doc(Project.class);
        if (project.getEndDate() != null && project.getStartDate() != null
                && project.getEndDate().isBefore(project.getStartDate())) {
            throw new BaobabValidationException("Project end date cannot be before start date.");
        }
    }
}
```

## Annotated hook

```java
@Component
public class ProjectHooks {

    @BaobabHook(resource = "Project", event = HookEvent.AFTER_SAVE,
                mode = HookExecutionMode.ASYNC, order = 50)
    public void publishActivity(Project project, HookContext context) {
        // Notify, publish realtime events or queue follow-up work.
    }
}
```

`HookEvent`: `BEFORE_VALIDATE`, `BEFORE_SAVE`, `AFTER_SAVE`, `BEFORE_DELETE`, `AFTER_DELETE`. `mode` defaults to `SYNC`; `order` defaults to 100 and lower runs first. The method takes the document, the `HookContext`, or both.

## HookContext

```java
context.tenantId(); context.userId(); context.requestId(); context.roles();
context.systemMode(); context.event();
context.doc(Project.class);          // Current document
context.oldDoc(Project.class);       // Previous, when loaded
context.documentType(); context.documentName(); context.documentId();
context.value("status", String.class);
context.oldValue("status", String.class);
context.hasChanged("status");
context.became(Stage::isApproved);   // this save moved it there (workflow or final-document stage; see Baobab.stage)
context.sharedState().put("project.statusChanged", true);   // Survives across the stages of one save
```

Use `fieldname` values (`assigned_to`), not Java names.

## React to another app's documents

No compile dependency needed. Take `BaobabDocument` and read by name:

```java
@BaobabHook(resource = "Project", event = HookEvent.AFTER_SAVE, mode = HookExecutionMode.ASYNC)
public void onProjectSaved(BaobabDocument project, HookContext context) {
    if (context.hasChanged("status") && "Done".equals(context.value("status", String.class))) {
        // React to the milestone.
    }
}
```

The contract is the document name and field names. Declare the other app as a dependency when yours cannot work without it.

## Async hook behaviour

Scheduled after commit; not run on rollback. With no transaction, scheduling is immediate. It restores the tenant and actor. Failures go to `ExceptionLog` with source `hook`. It is in memory, so a server stop loses queued work, and completion order is not guaranteed. A full pool runs work on the caller's thread.

## Document methods

For a named action on one record:

```java
@BaobabMethod
public Map<String, Object> approve(Expense expense, Map<String, Object> args) {
    if (!"Submitted".equals(expense.getStatus())) {
        throw new BaobabValidationException("Only submitted expenses can be approved.");
    }
    expense.setStatus("Approved");
    Expense saved = save(expense);
    return Map.of("name", saved.getName(), "status", saved.getStatus());
}
```

```http
POST /api/document/Expense/EXP-2026-00001/method/approve
{"comment": "Approved in weekly review"}
```

`com.baobab.core.controller.BaobabMethod`. The method receives the loaded document and the body. The caller needs WRITE on the document, nothing more, so add stricter checks inside. Only annotated methods are callable. Desk scripts use `baobab.call_method`.

## Command endpoints

Generic CRUD is not a business operation. Use a command when you must check ownership, state or allowed fields:

```java
@RestController
@RequestMapping("/api/expenses")
public class ExpenseCommands {

    private final ExpenseService expenses;

    public ExpenseCommands(ExpenseService expenses) { this.expenses = expenses; }

    @PostMapping("/{name}/submit")
    @PreAuthorize("hasPermission('Expense', 'WRITE')")
    public Map<String, Object> submit(@PathVariable String name) {
        Expense expense = expenses.getDocument("Expense", name)
                .orElseThrow(() -> new BaobabNotFoundException("Expense", name));
        // Check ownership and state here, then save through the service.
        return Map.of("status", expenses.save(expense).getStatus());
    }
}
```

`hasPermission('<Document>', 'READ|CREATE|WRITE|DELETE')` is the framework's evaluator for the type. To check the one record the method acts on, use `hasPermission(#name, '<Document>', 'WRITE')` or `@BaobabCan(document = "<Document>", action = "submit", record = "#name")`: they apply its record scopes, shares and relations, and refuse a missing record. The request filter supplies tenant and actor.

Trusted changes the user may not make directly, such as a total on a parent:

```java
Baobab.asSystem(() -> projectService.save(project));
```

## Approvals

Use a workflow file, not hand-built stages: see the `baobab-workflows` skill. It covers committees and quorums, vetoes,
returns, conditions, locked fields, races between approvers and the journey. Write hooks on `HookEvent.WORKFLOW_TRANSITION`
or `WORKFLOW_TRANSITIONED` for rules a workflow move must run, and named Java rules (`WorkflowCheck`, `WorkflowScope`,
`WorkflowApprovers`, `WorkflowCondition`) for branch, limit and completeness checks.

## Testing rules

Test the invalid case and every entry path that must enforce the rule. See `baobab-testing`.

## Structured audit

Use `Baobab.activity()` for an app's own steps: `.record("loan.submitted", loan)`, `.event("loan.approved").about(loan).label(..).detail(..).record()`, and `.latest(loan, "loan.*")` to ask where a record is. Keep the status rules depend on in the document.

Give an app's refusals codes: an `ErrorCodeCatalog` bean with `new ErrorCode("LOAN-10", "OVER_LIMIT", 400, meaning, advice)`, thrown with `OVER_LIMIT.failure(message)`.

Beneath it, `AuditRecorder.record(action,type,id)` and `AuditEventRequest.builder()` append trusted custom events
asynchronously after commit; apply user-facing authorization first. Use AuditCategory/AuditOutcome and
AuditFields constants. Details cap16KiB and mask structural secret keys; omit free-text secrets and snapshots.
Lifecycle audit submissions are released only after commit; Version retains transactional field diffs. Core AuditEvent is
read-only in Desk/REST and normal service saves, but trusted service deletion remains available for app-owned
maintenance. No framework audit expiry/purge/archive policy. See docs/build/activity-audit.mdx.

AuditRecorder.record(...) defaults to bounded asynchronous append after commit; its ID is a submission reference, not a receipt. Use recordSync(...) explicitly for atomic evidence that may reject the business transaction. Version field diffs remain transactional. Do not enqueue one BackgroundJob per audit event.
