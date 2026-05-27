# Baobab Service Lifecycle

This document defines the intended role of `BaseService<T>` in Baobab.

The earlier jot was strong because it identified a core truth:

`BaseService` is the orchestration spine of the framework.

If Baobab is going to behave consistently, then all important document operations should pass through a common lifecycle regardless of where the request came from.

## 1. Why BaseService Matters

Baobab will have many entry points over time:

- generic REST API,
- background jobs,
- hooks,
- exposed method calls,
- internal service-to-service calls,
- batch operations later.

If each entry path implements save, update, delete, naming, validation, and hook execution differently, the framework becomes inconsistent very quickly.

`BaseService<T>` exists to prevent that.

## 2. Core Architectural Role

`BaseService<T>` should be the default lifecycle orchestrator for document-like resources.

Its job is to coordinate:

- metadata-aware behavior,
- naming,
- validation,
- hook execution,
- persistence,
- transaction boundaries,
- and standard lifecycle sequencing.

It should not be the database itself, and it should not replace metadata as the source of truth. It is the execution layer that turns the resource model into consistent runtime behavior.

## 3. The Main Rule

The clearest rule for Baobab is:

> No matter how a document is created or changed, it should go through the same core lifecycle.

That means:

- a REST create,
- a background import,
- a custom module action,
- or an exposed backend method

should all converge into the same lifecycle path unless there is a very explicit reason not to.

## 4. Main Dependencies of BaseService

Your jot named the right core collaborators. `BaseService` will likely depend on:

- `BaobabDB`
- `NamingService`
- `BaobabHookManager`
- metadata registry or resource metadata service
- possibly validation and mapping helpers later

These are good service-level dependencies because they each own a different concern.

## 5. What BaseService Should Probably Know

The earlier example used:

- `getDocType()`
- `getEntityClass()`

That still makes sense conceptually, but I would broaden the idea slightly.

`BaseService` should have access to:

- the resource identity,
- the Java class for the concrete resource,
- the metadata definition for the resource,
- and the storage/runtime rules derived from metadata.

The important refinement is that metadata should inform behavior, not only a hardcoded doc type string.

## 6. Core Read Operations

The earlier jot included `getDoc(name)` and `getList()`. Those are foundational and should remain part of the baseline service contract.

Expected read responsibilities:

- resolve resource lookup through metadata and persistence rules,
- fetch a single document by business name,
- fetch lists with filters, paging, and ordering later,
- ensure tenant scoping is always respected by delegating to `BaobabDB`.

Read operations may look simple, but they are still part of the framework contract.

## 7. Create Lifecycle

The create path from your jot is very close to the right shape.

The conceptual flow should be something like:

1. instantiate or accept a resource object,
2. attach system fields such as UUID and audit context,
3. resolve tenant and owner context,
4. assign business name if needed through `NamingService`,
5. validate the resource,
6. execute framework and module `before_save` hooks,
7. persist through `BaobabDB`,
8. execute `after_save` hooks,
9. return the persisted document.

This is one of the most important contracts in the whole framework.

## 8. Update Lifecycle

Update should not be treated as a completely different path. It should be a variation of save lifecycle logic.

The likely flow is:

1. load existing resource,
2. merge incoming changes according to mapping rules,
3. preserve system identity and protected fields,
4. validate,
5. execute `before_save` hooks,
6. persist through `BaobabDB`,
7. execute `after_save` hooks,
8. return the saved document.

The important idea is consistency. Create and update should share most of the same lifecycle rules.

## 9. Delete Lifecycle

The delete path in your jot is also useful, especially the idea that Baobab may avoid destructive deletion by default.

Recommended lifecycle:

1. load the target document,
2. execute `before_delete` or `on_trash` hooks,
3. enforce link and dependency rules,
4. archive, soft-delete, cancel, or retire according to metadata and environment policy,
5. execute `after_delete` hooks if appropriate.

For Baobab, deletion should probably be more conservative than plain hard delete, especially in sensitive domains.

## 10. Naming in the Lifecycle

The jot correctly places naming before persistence.

That is important because:

- the business name may be required for user-facing references,
- hooks may need access to the assigned name,
- and uniqueness needs to be enforced before insert.

`NamingService` should therefore be a first-class part of the create lifecycle, not an afterthought.

## 11. Tenant and Security Context

Your jot also implies something important even when it is not said loudly:

`BaseService` should run inside a tenant-aware execution context.

That means:

- tenant context should already be available when service logic runs,
- persistence should automatically enforce tenant scope,
- and service logic should not need to manually add tenant filters everywhere.

This is essential to Baobab's multi-tenant safety model.

## 12. Hook Execution

The use of a `BaobabHookManager` in the jot is exactly right directionally.

Hooks give Baobab a way to let one module react to another resource lifecycle without hard wiring modules together.

The service lifecycle is the natural place where those hooks should fire, because that is where the framework can guarantee consistent sequencing.

Typical hook points:

- `before_validate`
- `before_save`
- `after_save`
- `before_delete`
- `after_delete`
- workflow-related hooks later

## 13. Transactions

One of the strongest parts of your jot is the use of transactions.

Create, update, and delete operations should generally be transactional because they may involve:

- naming,
- validation,
- document persistence,
- hook-triggered side effects,
- and related writes.

The framework should define where the transaction boundary lives, and `BaseService` is a good candidate for that boundary.

Important caution:

we should think carefully later about whether all `after_save` hooks belong inside the same transaction, because some side effects may be better modeled as post-commit actions. But the general transactional direction is correct.

## 14. Custom Service Methods

The `VehicleService.decommission()` example is helpful because it shows how domain services extend the base behavior.

I would refine one thing, though:

custom methods should ideally reuse the same lifecycle path rather than bypassing it with a direct `db.save(v)` unless that is truly intentional.

For example, a domain action like `decommission` should conceptually:

- load the resource,
- apply a domain change,
- invoke the normal save/update lifecycle,
- and therefore still trigger validation, hooks, and standard persistence rules.

That keeps the framework honest.

## 15. Good Separation of Responsibilities

The clean split now looks like this:

- `BaseBResource` holds the common runtime document shape,
- `BaseService` orchestrates lifecycle behavior,
- `BaobabHookManager` coordinates decoupled extension points,
- `NamingService` assigns business-readable names,
- `BaobabDB` performs tenant-safe persistence.

That is a very strong foundation.

## 16. What BaseService Should Not Try to Do

`BaseService` should not become:

- the metadata authoring system,
- the HTTP controller,
- the raw database layer,
- the only place where business logic may exist,
- or a dumping ground for every cross-cutting concern.

Its value comes from being a disciplined orchestration layer.

## 17. Relationship to Zero-Code APIs

Your summary point about zero-boilerplate CRUD is still exactly right.

Once a resource service exists, the generic controller should be able to route requests into it and get consistent framework behavior immediately.

That means:

- resource definition enables platform behavior,
- service lifecycle makes the behavior reliable,
- custom service code only needs to handle true domain-specific needs.

## 18. Relationship to Type Safety

The generic type parameter in `BaseService<T>` is an important part of the Baobab compromise between metadata flexibility and Java safety.

It allows:

- typed service methods,
- typed resource handling,
- compiler help for domain-specific extensions,
- and safe evolution of generated and public model classes.

That is a meaningful advantage over a purely dynamic runtime.

## 19. Recommended V1 Lifecycle Contract

For v1, the minimum lifecycle contract should probably include:

- `getDoc`
- `getList`
- `create`
- `update`
- `delete`
- naming integration,
- tenant-aware persistence,
- `before_save`
- `after_save`
- basic delete hooks

This is enough to prove the framework concept without overreaching.

## 20. Best Refinements Over the Earlier Jot

The original note was very good. The refinements I would keep are:

- metadata should inform the service lifecycle, not only hardcoded doc type strings,
- custom domain methods should usually flow back through the standard lifecycle,
- delete should remain conservative and policy-driven,
- transaction boundaries should be explicit,
- and hooks should be treated as part of the lifecycle contract, not as optional extras.

These changes preserve the spirit while making the framework more robust.

## 21. Best Summary

The right way to think about `BaseService<T>` is:

It is the place where Baobab turns a metadata-defined resource into a consistent operational document lifecycle.

If the framework has a runtime heart, `BaseService` is very close to it.
