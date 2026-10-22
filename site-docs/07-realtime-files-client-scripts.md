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

The clean listener entry points are:

- implement `BaobabRealtimeListener`
- or observe `BaobabRealtimePublishedEvent` with Spring events

That means one app can publish realtime activity and a different app can listen without adding a save-hook dependency.

### Mentions and persistence

Realtime can carry user-directed notifications because the publisher supports user destinations like `/queue/notifications`.

Today, realtime delivery itself is transient:

- the websocket message is pushed live
- the durable record still lives in persisted documents such as `Comment`, `Version`, `File`, and other business documents
- there is not yet a separate first-class persisted `Notification` document behind every websocket event

So if you want mention-style behavior today, the practical pattern is:

1. persist the underlying business event, for example a `Comment`
2. publish a user notification in realtime
3. let listeners fan out extra side effects if needed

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
- `ClientScript` itself is a core document with `track_changes: true`
- script edits therefore participate in Version history
- runtime descriptor exposes it to the desk
- the desk later injects it into its form runtime

This gives a Baobab equivalent of "client script" customization without moving the source of truth into the frontend repo.

### Runtime context inside client scripts

Client scripts do not run blind.

The desk injects runtime context through `frm.metadata`, including:

- current user
- tenant
- module
- document permission map
- module permission map
- lifecycle flags like `is_new` and `readonly`

That lets developers write practical desk logic such as:

- hide a field for non-developers
- lock a form when the user cannot write
- change behavior depending on module access

See [14-security-permissions-and-frm-metadata.md](./14-security-permissions-and-frm-metadata.md) for the full contract and examples.
