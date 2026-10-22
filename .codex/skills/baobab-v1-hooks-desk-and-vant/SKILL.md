---
name: baobab-v1-hooks-desk-and-vant
description: Use when implementing or reasoning about Baobab hook execution, listener ordering, desk-facing document runtime contracts, Vant authoring payloads, or baobab-client/backend integration. Covers hook types and sequence, desk runtime descriptors, current Vant authoring persistence, and how baobab-client consumes backend document contracts.
---

# Baobab Hooks, Desk, and Vant

Use current code and client contracts first.

## Hooks

Current hook layers:

1. Document listeners via `BaobabDocumentListener`
2. Annotation-driven hooks via `BaobabHookProcessor`
3. Sync and async execution modes through `HookManager`
4. Realtime and audit behavior that may be triggered after save

Current sequence rule:

1. Lifecycle enters `DocumentService.save(...)`
2. `BEFORE_VALIDATE`
3. validation
4. `BEFORE_SAVE`
5. persistence
6. `AFTER_SAVE`
7. async hooks are dispatched without blocking the main transaction path where configured

Ordering rule:

1. Hooks for the same document/event are sorted by explicit `order`
2. Lower order runs first
3. Sync hooks can stop the flow by throwing a Baobab exception
4. Async hooks should be used for fire-and-forget notifications and side effects

Important files:

- `baobab-core/src/main/java/com/baobab/core/hooks/HookManager.java`
- `baobab-core/src/main/java/com/baobab/core/hooks/BaobabHookProcessor.java`
- `baobab-core/src/main/java/com/baobab/core/hooks/BaobabDocumentListenerProcessor.java`

## Desk and runtime contracts

Current desk-facing document runtime is assembled from:

1. metadata definition
2. authoring/Vant schema
3. optional client script

Key files:

- `baobab-server/src/main/java/com/baobab/server/api/BaobabMetadataController.java`
- `baobab-server/src/main/java/com/baobab/server/authoring/BaobabDocumentRuntimeService.java`
- `baobab-server/src/main/java/com/baobab/server/authoring/BaobabDocumentRuntimeDescriptor.java`
- `baobab-client/src/app/features/document-view/`
- `baobab-client/src/app/utils/helpers/schema-flattener.ts`

## Vant authoring

Current rule:

1. The backend should store and return valid Vant-oriented authoring JSON.
2. The backend extracts only the smaller Baobab contract it needs for persistence and generation.
3. The source-of-truth authoring JSON must be written back into app resources on authoring save.

Important files:

- `baobab-server/src/main/java/com/baobab/server/authoring/BaobabAuthoringContractFactory.java`
- `baobab-server/src/main/java/com/baobab/server/authoring/BaobabVantSchemaSynthesizer.java`
- `baobab-server/src/main/java/com/baobab/server/authoring/WorkspaceBaobabDocumentBlueprintWriter.java`
- `baobab-client/src/app/features/document-view/vant-wrapper/`

When changing backend desk contracts:

1. Inspect `baobab-client/src/app` first.
2. Preserve fields the client already expects.
3. Prefer constants over loose strings for transport contract keys.
4. Add tests for runtime descriptor or authoring persistence when practical.

Do not:

- Treat old implementation notes as more authoritative than current client/backend code
- Return synthetic payloads that are not valid for the desk runtime
- Add hook logic without considering sync/async ordering and failure semantics
