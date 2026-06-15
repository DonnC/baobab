# Realtime, Files, and Client Scripts

These are the main user-facing runtime extension channels.

## Realtime

Baobab uses a model-based realtime dispatch API.

Developers publish via `RealtimeDispatchRequest`.

Example:

```java
realtimeService.publish(RealtimeDispatchRequest.builder()
        .tenantId("tenant-alpha")
        .destination("/topic/loan/projects")
        .category("loan.project.milestone")
        .title("Loan operations project milestone")
        .message("Project Loan Collections Phase 1 moved to Active.")
        .payload(Map.of("project_name", "Loan Collections Phase 1"))
        .build());
```

Current audiences:

- tenant broadcasts
- user notifications
- document event channels

### Can developers also listen to published realtime events?

Yes, but that is a separate concern from document hooks.

The clean pattern is:

- document hooks react to lifecycle events
- realtime listeners react to published message events

In server-side code, this is typically done through application event listeners around the realtime publishing path, not by pretending realtime is a save hook.

## Files

Baobab has a core `File` document and built-in storage support.

Out of the box, the framework supports:

- storing file metadata in the `File` document
- storing file bytes in the filesystem provider
- resolving public file access
- attaching files to other documents by document id

The design also allows developers to swap storage providers later.

Examples:

- local filesystem
- object storage
- private enterprise file services

## Client scripts

Client scripts are per-document scripts persisted by the backend and returned in the document runtime bundle for the desk.

Current behavior:

- script is stored as document metadata/runtime content
- script can be enabled or disabled
- runtime descriptor exposes it to the desk
- the desk later injects it into its form runtime

This gives a Baobab equivalent of "client script" customization without moving the source of truth into the frontend repo.

