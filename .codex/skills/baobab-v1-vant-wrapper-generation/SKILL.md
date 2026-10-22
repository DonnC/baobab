---
name: baobab-v1-vant-wrapper-generation
description: Use when interpreting Vant Flow definitions into Baobab document metadata, generated classes, storage strategy, relation semantics, or desk runtime authoring features such as client-script support.
---

# Baobab Vant Integration

Use this skill when work sits between Vant-authored models and Baobab backend behavior.

Primary references:

- `C:\Users\DEVELOPER\Documents\Personal\Personal\Projects\vant-flow`
- `C:\Users\DEVELOPER\Documents\Personal\Personal\Projects\baobab\baobab-client\src\app`
- `/docs/impl/dynamic-class-gen.md`
- `/docs/impl/baobab-db-relations.md`

Core rules:

1. Keep the Vant authoring contract intact and treat the raw Vant document JSON as the authored source of truth.
2. Put Baobab-specific interpretation in a stable backend layer, not in scattered one-off adapters.
3. Ensure field-type mapping, storage strategy, and generated Java typing remain deterministic.
4. Respect relation semantics for link and table fields all the way through generation, schema prep, and hydration.
5. Persist authoring/runtime artifacts the desk will need later, such as detached client scripts.
6. Check `baobab-client` before changing backend payload shapes; the current Angular contract is part of the truth, not an afterthought.

Authoring and runtime contract rules:

- Save `vant_schema` as raw JSON and avoid copying large frontend-only models into Java classes.
- Derive the lighter Baobab extracted contract from `vant_schema` or enrich a provided extracted payload when present.
- Prefer detached `client_script` persistence over leaving script source embedded in `vant_schema`.
- Runtime form loading should return a single descriptor containing `vant_schema`, `document_schema`, `client_script`, and `script_editor`.
- If no authored `vant_schema` exists yet, synthesize a valid fallback Vant schema from backend metadata so the desk can still render the form.

Client-script guidance:

- Model client scripts as persisted backend data associated with a chosen document.
- Expose a runtime descriptor the desk can load when rendering a form.
- Keep the editor contract explicit enough for a Vant script editor with autocomplete and preview support.
- Treat the script runtime API, editor provider, and preview capability as backend-described metadata, not hardcoded frontend guesses.

Default implementation bias:

- UI-only constructs should stay out of persistence unless they drive a backend/runtime contract.
- Complex rich structures should default toward JSON payload storage unless there is a strong reason to materialize them physically.
- Use Vant's own lighter extraction helpers, such as `extractBaobabDocumentContract`, as the shape guide when deciding what the backend truly needs.
