# Baobab Audit and Timeline Strategy

This document defines the intended approach for auditing, change history, and document timelines in Baobab.

The core direction in your jot is strong:

- audit should be centralized,
- comments should be centralized,
- history should be visible in the UI,
- and none of this should require every module team to reinvent the same plumbing.

That fits Baobab very well.

## 1. Why Audit Matters in Baobab

Baobab is being designed for controlled enterprise environments where traceability matters.

That means the framework should treat audit history as a first-class platform feature, not an optional afterthought.

A good Baobab audit model should answer:

- who changed a document,
- when they changed it,
- what fields changed,
- what the previous and new values were,
- which tenant the action belonged to,
- and what kind of action occurred.

This is useful for operations, accountability, debugging, and compliance.

## 2. Audit as a Framework Capability

Audit should not depend on each app team manually writing logging code in every service.

Instead, Baobab should provide a framework-level audit service that integrates with the standard resource lifecycle.

That means:

- create,
- update,
- delete,
- workflow transitions later,
- and possibly metadata changes

should all be auditable through common framework behavior.

## 3. AOP vs Service-Lifecycle Integration

Your jot suggested Spring AOP to intercept persistence calls. That is a valid technique, but I would refine the architecture slightly.

Recommended direction:

- the primary audit model should be anchored in the `BaseService` lifecycle,
- AOP may be used as supporting plumbing in selected places,
- but critical audit logic should not depend entirely on invisible interception.

Why:

- `BaseService` already defines the trusted save/update/delete lifecycle,
- lifecycle-based auditing is easier to reason about,
- and it keeps the framework behavior explicit.

So the principle should be:

Audit is a lifecycle concern first. AOP is optional implementation support, not the conceptual foundation.

## 4. What Should Be Audited

Baobab should at minimum audit:

- document creation,
- document updates,
- document deletion, archival, or retirement,
- metadata-driven structural changes where relevant,
- and possibly exposed-method actions that materially change business state.

Not every internal read operation needs auditing, but state-changing actions generally should be auditable.

## 5. Audit Entry Shape

Your proposed `baobab_audit` idea is good. A centralized audit table makes sense.

A typical audit record should probably include:

- `id`
- `tenant_id`
- `doc_id`
- `doc_type`
- `doc_name`
- `action_type`
- `actor`
- `change_log`
- `created_at`
- optional request or correlation metadata

Recommended meanings:

- `id`: audit entry identifier
- `tenant_id`: tenant boundary for the audit record
- `doc_id`: internal UUID of the resource
- `doc_type`: resource type such as `Vehicle` or `Loan`
- `doc_name`: business-readable identifier for easier display
- `action_type`: `create`, `update`, `delete`, `submit`, `cancel`, etc.
- `actor`: user or system principal responsible
- `change_log`: JSONB diff payload
- `created_at`: timestamp of the action

This is richer than the earlier jot and will likely pay off later.

## 6. Change Log Format

The JSONB `change_log` idea is a strong fit for Baobab because documents are metadata-driven and can contain dynamic fields.

The diff payload should probably capture:

- field identity,
- old value,
- new value,
- and possibly display metadata for UI rendering later.

A conceptual diff entry might look like:

```json
{
  "status": { "from": "Open", "to": "Closed" },
  "priority": { "from": "Medium", "to": "High" }
}
```

That is simple, readable, and flexible enough for both physical and JSONB-backed fields.

## 7. Audit Scope: Physical and Dynamic Fields

One of the advantages of Baobab's metadata-driven model is that the audit layer can work across:

- strongly modeled physical fields,
- and dynamic JSONB-backed fields.

That means the audit system should not care too much about where the field is stored. It should care about the logical document delta.

This is another reason metadata-aware diffing is valuable.

## 8. Recommended Diff Strategy

The older jot used object-to-map conversion and field comparison. That is a good starting idea.

Architecturally, I would refine it like this:

- compare old and new logical document views,
- normalize both physical fields and dynamic fields into one comparable structure,
- exclude framework noise fields where appropriate,
- and produce a stable diff payload for storage.

This is better than naïvely diffing every Java property.

Examples of fields we may want to treat carefully:

- modified timestamp,
- last accessed timestamps,
- generated internal fields,
- internal helper structures not meant for audit display.

## 9. Create, Update, and Delete Semantics

Audit entries should distinguish action types clearly.

### Create

Recommended behavior:

- log a create entry,
- optionally include initial field values,
- or include a summarized creation payload depending on policy.

### Update

Recommended behavior:

- store the field diff,
- include actor and tenant information,
- keep the change log compact and readable.

### Delete or Archive

Recommended behavior:

- log that the resource was archived, deleted, cancelled, or retired,
- include the policy path taken,
- do not rely on the resource simply disappearing from storage.

This fits the broader Baobab safety-first model.

## 10. Destructive Change and Archival

Your deletion notes fit Baobab well and align with the migration strategy.

Recommended rules:

- field removal should default to metadata retirement, not immediate data destruction,
- document deletion should prefer archive or soft-delete behavior where the domain requires it,
- application or schema removal should preserve exportable history,
- and audit history itself should be retained under a clear data retention policy.

This is especially important for bank-like environments.

## 11. Metadata and Structural Audit

Baobab should eventually distinguish between:

- business document audit,
- and metadata/schema audit.

These are related, but not identical.

Examples:

- updating a `Vehicle` record is a document audit event,
- changing the `Vehicle` BResource definition is a metadata audit event,
- renaming or retiring a field is a structural audit event.

Both matter, and Baobab may eventually need separate but related audit streams for them.

## 12. Multi-Tenant Safety

Your tenant-awareness point is essential.

The audit system must be tenant-aware by design.

That means:

- every audit record includes `tenant_id`,
- audit queries must be tenant-filtered through `BaobabDB`,
- and the UI must never expose timeline events across tenant boundaries.

Audit history is often even more sensitive than live operational data, so this must be enforced centrally.

## 13. Timeline and Comments

Your second jot adds another important idea: the document history should not be only a raw audit log. It should become a usable document timeline.

That timeline may combine:

- system audit events,
- user comments,
- workflow actions later,
- and possibly attachments or notifications later.

This is a better user experience than keeping audit and collaboration totally separate in the UI.

## 14. Comment Model

A dedicated `baobab_comments` table still makes sense.

A comment record should probably include:

- `id`
- `tenant_id`
- `doc_id`
- `doc_type`
- `actor`
- `comment_text`
- `is_deleted`
- `created_at`
- optional parent or thread metadata later

This is simple and compatible with the social-style timeline you described.

## 15. Timeline as a Unified Feed

The best UX direction is probably a unified timeline feed for each document.

That feed would merge:

- audit entries,
- comments,
- and later perhaps system events

into a single chronological view.

That means the backend should eventually support a timeline service that can assemble these different event sources into one normalized stream for the desk UI.

## 16. Where Audit Logic Should Fire

I would refine the integration point like this:

- `BaseService.create` triggers create audit after successful persistence,
- `BaseService.update` computes diff and triggers update audit,
- `BaseService.delete` or archive path triggers delete audit,
- metadata mutation flows trigger structural audit through the metadata/migration services,
- comment actions go through a dedicated comment service.

This keeps the responsibilities understandable.

## 17. Relationship to Hooks

Audit should not be modeled as just another user-defined hook.

Why:

- auditing is a framework guarantee,
- it should not be disabled accidentally by module teams,
- and it is too important to leave entirely to extension logic.

Hooks may enrich audit behavior later, but the base audit trail should belong to the framework core.

## 18. Comment Service Direction

Your `BaobabCommentService` idea is a good platform feature.

I would refine it into a service that handles:

- add comment,
- list timeline comments,
- soft-delete comment,
- and permission checks for comment actions.

Later, mentions, attachments, or threaded discussion could be added, but those are not necessary for v1.

## 19. Recommended V1 Scope

For v1, I would keep the audit and timeline scope focused:

- audit create, update, and delete events,
- store update diffs as JSONB,
- include tenant and actor on every audit record,
- provide document comments,
- provide a unified document timeline endpoint,
- and use soft-delete for comments.

That is already a strong and useful baseline.

## 20. Key Refinements Over the Original Jot

The original direction was strong. The refinements I would keep are:

- anchor auditing in the service lifecycle first, not only in AOP,
- keep AOP as optional infrastructure support,
- treat audit and comments as separate storage models but one timeline experience,
- distinguish document audit from metadata/schema audit,
- and make tenant-aware audit access a non-negotiable framework rule.

These refinements make the idea more operationally reliable.

## 21. Best Summary

The right Baobab mental model is:

- audit history is a core framework guarantee,
- comments are a core collaboration feature,
- both are tenant-aware,
- both feed a document timeline,
- and the service lifecycle is the most trustworthy place to trigger them.

That gives Baobab a strong foundation for traceability and collaboration.
