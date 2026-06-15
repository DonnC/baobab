# Task and Loan Examples

This page ties the example apps back to real Baobab concepts.

## Task app examples

The task app demonstrates:

- `Project` document
- `Task` document
- `SubTaskItem` child rows
- project-to-task linking
- task-to-subtask one-to-many handling
- sync listeners
- async hooks
- comment creation
- file and realtime patterns

## Loan app examples

The loan app demonstrates:

- a simple business document
- a custom `LoanService`
- a decoupled hook that listens to another app's `Project` lifecycle

## Cross-app hook example

This is the important pattern:

- `loan-manager` does not import the task app `Project` class
- it listens by document name: `Project`
- it reads values from `HookContext`
- it reacts only when the project looks relevant to loan operations

Example:

```java
@BaobabHook(resource = "Project", event = HookEvent.AFTER_SAVE, mode = HookExecutionMode.ASYNC, order = 80)
public void observeTaskProjectLifecycle(BaobabDocument document, HookContext context) {
    String projectName = context.value("project_name", String.class);
    String status = context.value("status", String.class);
    if (!context.hasChanged("status")) {
        return;
    }
    if ("Active".equalsIgnoreCase(status)) {
        loanService.recordExternalProjectMilestone(projectName, status, context);
    }
}
```

Why this is good:

- no compile-time dependency on the task app model
- still uses framework lifecycle guarantees
- easy to move into another app later
- good example of modular business reactions

## Example business scenario

Imagine a collections department uses the task app to manage recovery programs.

When a task app `Project` named `Loan Collections Phase 1` moves from `Planning` to `Active`:

- the task app saves the project normally
- task app hooks still run
- loan-manager asynchronously observes that status change
- loan-manager records a milestone and publishes a loan-ops realtime event

That is decoupled inter-app behavior done the Baobab way.

