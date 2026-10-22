# Hooks

Hooks are the lifecycle reaction system of Baobab.

They let apps extend document behavior without tightly embedding every concern into a single service.

## Hook layers

Baobab supports two main layers.

### 1. Document listeners

Best for structured, document-owned lifecycle logic.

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

### 2. Annotated hooks

Best for extension-style reactions.

```java
@Component
public class ProjectHooks {

    @BaobabHook(resource = "Project", event = HookEvent.AFTER_SAVE, mode = HookExecutionMode.ASYNC)
    public void publishProjectActivity(Project project, HookContext context) {
        // notify, emit realtime, enqueue jobs
    }
}
```

## Lifecycle order

Current execution order is:

1. `BEFORE_VALIDATE`
2. validation
3. `BEFORE_SAVE`
4. persistence
5. `AFTER_SAVE`
6. async hooks dispatch after the main save path

For multiple hooks on the same document and event:

1. document listeners run before annotated hooks
2. lower `order` runs first
3. ties are resolved by registration sequence

## Sync vs async

### Sync hooks

Use sync hooks when the operation must stop on failure.

Examples:

- validation
- accounting integrity checks
- loan eligibility rules
- document normalization

### Async hooks

Use async hooks for side effects that should not block the main save.

Examples:

- notifications
- analytics
- audit fan-out
- downstream sync jobs

## Hook context

`HookContext` gives you:

- tenant
- user
- roles
- request id
- event
- current document
- old document
- shared state map
- convenient field access helpers

Example:

```java
String status = context.value("status", String.class);
boolean changed = context.hasChanged("status");
context.sharedState().put("loan.projectChecked", true);
```

## Log-friendly context

`HookContext` now renders as a compact lifecycle summary instead of the default object identity.

Typical shape:

```text
HookContext{event=AFTER_SAVE, requestId='...', tenantId='tenant-alpha', userId='developer@baobab.local', systemMode=false, documentType='Project', documentName='Project 2', documentId=..., oldDocumentName='Project 2', oldDocumentId=..., sharedKeys=[project.activatedNow]}
```

## Decoupled cross-app listening

This is the important pattern.

An app can listen to another app's document without a compile-time dependency on that app's typed class.

Use:

- `@BaobabHook(resource = "Project", ...)`
- `BaobabDocument` or `HookContext` instead of importing the other app's Java model
- field access by `context.value("field_name", ...)`

Example from `loan-manager` listening to `task` app `Project` saves:

```java
@BaobabHook(resource = "Project", event = HookEvent.AFTER_SAVE, mode = HookExecutionMode.ASYNC)
public void observeTaskProjectLifecycle(BaobabDocument document, HookContext context) {
    String projectName = context.value("project_name", String.class);
    String status = context.value("status", String.class);
    if (context.hasChanged("status") && "Active".equalsIgnoreCase(status)) {
        loanService.recordExternalProjectMilestone(projectName, status, context);
    }
}
```

This keeps the apps decoupled because:

- the loan app does not import `com.baobab.task.document.Project`
- the contract is the document name plus known field names
- the hook still runs through the shared framework lifecycle

Important:

- the hook must be registered from an installed app module
- the hook method still runs for every matching document event
- any business filter inside the hook still decides whether it does meaningful work

In the current `loan-manager` example, the hook only acts when the project content looks loan-related, for example `loan`, `collections`, or `recovery`, and when the status changed into a milestone state such as `Active` or `Done`.

## Hook flow diagram

```mermaid
sequenceDiagram
    participant Service as DocumentService
    participant HM as HookManager
    participant DL as Document Listener
    participant AH as Annotated Hook
    participant AS as Async Dispatcher

    Service->>HM: BEFORE_SAVE
    HM->>DL: run first
    HM->>AH: run sync hooks
    Service->>Service: persist
    Service->>HM: AFTER_SAVE
    HM->>DL: run sync after-save listeners
    HM->>AH: run sync annotated hooks
    HM->>AS: dispatch async hooks
```
