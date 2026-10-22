---
name: baobab-v1-runtime-resource-api
description: Use when implementing or modifying the executable request path that connects HTTP/WebSocket entry, tenant context, generic document controllers, lifecycle services, client-script runtime descriptors, and BaobabDB persistence.
---

# Baobab Runtime Document API

Use this skill for the executable runtime chain:

- request entry
- auth and tenant context
- generic document APIs
- lifecycle orchestration
- persistence and realtime publication

Primary references:

- `/docs/core-docs/`
- `/docs/hooks-101.md`
- `/docs/code-samples/hook-management.md`
- `C:\Users\DEVELOPER\Documents\Personal\Personal\Projects\baobab\baobab-client\src\app`

Core rules:

1. Request boundaries must establish actor and tenant execution exactly once.
2. Generic document endpoints should stay metadata-driven and lightweight.
3. Controllers should delegate lifecycle and persistence work into services, not rebuild framework behavior.
4. Realtime publication, hook dispatch, and client-script runtime descriptor loading should be reusable services, not controller-only helpers.
5. Keep response contracts explicit when the desk or other clients depend on them.
6. Treat the existing `baobab-client` transport models as a first-class contract check before changing backend response shapes.

For backend API additions:

- Prefer stable DTO/record models over many loose method arguments.
- Use constants for headers, destinations, field names, cache regions, and system document names.
- Avoid leaking temporary authoring-only models into runtime-facing endpoints if a proper persisted document exists.
- Paginate list-style endpoints by default when result size can grow materially.

Frontend-bridge guidance:

- When the desk needs form runtime data, return a single runtime descriptor bundle that includes `vant_schema`, `document_schema`, `client_script`, and editor/runtime hints.
- Keep the backend contract editor-aware so a Vant/Monaco integration can load the right API surface and preview behavior later.
- When authored Vant data exists, prefer returning that exact schema instead of rebuilding the document definition from backend field metadata.
