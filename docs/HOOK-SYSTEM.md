# Baobab Hook System

This document defines the intended design of the Baobab hook system.

Your jot captures a very important part of the framework: Baobab needs a way for modules to react to resource lifecycle events without tightly depending on each other's service internals.

That is exactly the kind of extensibility a modular monolith should have.

## 1. Why Hooks Matter

Baobab is meant to support independent business modules inside one runtime:

- Fleet,
- Accounts,
- Loans,
- Fraud,
- Notifications,
- and others.

Those modules will often need to respond to each other's events.

Examples:

- Accounts reacts when a Vehicle is saved,
- Notifications reacts when a Loan is approved,
- Fraud reacts when an Account is modified.

Hooks let this happen without forcing direct hard-coded service coupling everywhere.

## 2. Core Principle

The hook system should be:

- decentralized,
- annotation-driven,
- type-friendly,
- and integrated with the framework lifecycle.

That is one of Baobab's cleanest departures from a centralized hook file model.

## 3. The Annotation

The `@BaobabHook` idea is good and should remain central.

The conceptual contract is:

- a Spring-managed bean method declares it listens to a specific resource event,
- the framework discovers it,
- and the hook manager invokes it when that event occurs.

The event naming pattern like `Vehicle.before_save` is simple and understandable. It is a good starting convention.

## 4. The Registry

The `BaobabHookManager` or equivalent registry is also the right idea.

It should:

- hold the discovered hook registrations,
- map event keys to executable hook handlers,
- and provide the runtime entry point for hook invocation.

This gives the framework one clear place to manage hook execution behavior.

## 5. Discovery at Startup

Using a Spring `BeanPostProcessor` to discover hooks at startup is a sensible design.

It aligns with the way Baobab already relies on the Spring container and makes hook registration part of the application bootstrapping process.

A startup discovery flow like this is reasonable:

1. Spring initializes beans,
2. the hook processor scans bean methods,
3. methods annotated with `@BaobabHook` are registered,
4. the registry becomes available to `BaseService`.

This is a clean mechanism.

## 6. Relationship to BaseService

This is the most important integration point.

Hooks should fire from the trusted service lifecycle, not from random places.

That means:

- `BaseService.create` invokes `before_save` and `after_save`,
- `BaseService.update` invokes `before_save` and `after_save`,
- `BaseService.delete` invokes delete-related hooks,
- future workflow actions invoke their own lifecycle hooks.

This ensures consistent behavior across REST, jobs, and internal service calls.

## 7. Suggested Hook Points

The event model should probably begin with a small, stable set:

- `before_validate`
- `before_save`
- `after_save`
- `before_delete`
- `after_delete`

Possible later additions:

- `before_submit`
- `after_submit`
- `before_cancel`
- `after_cancel`

Starting small is wise.

## 8. Type Safety and Method Signatures

One of the good things about the annotation-driven Java model is that hook code can remain type-friendly.

For example:

- `Vehicle` hooks receive a `Vehicle`,
- `Loan` hooks receive a `Loan`,
- `Account` hooks receive an `Account`.

This is a real usability advantage over looser dynamic hook models.

It also makes hook code more navigable in the IDE.

## 9. Conditions and Filtering

Your jot mentioned an optional condition expression. That is a useful idea, but I would treat it as a later enhancement rather than a core dependency.

For v1:

- event registration,
- predictable execution order,
- and stable argument handling

matter more than expressive conditional logic.

Conditional execution can come later once the core hook model is solid.

## 10. Execution Model

The hook manager should define how hooks are executed for an event.

For v1, the simplest and safest default is:

- synchronous execution,
- inside the trusted lifecycle,
- in a defined order if ordering is later needed,
- with failures handled explicitly.

This fits the current architecture best.

## 11. Error Behavior

This is important enough to make explicit.

If a `before_save` hook fails, the save should generally fail.

If an `after_save` hook fails, we need a policy decision:

- fail the transaction,
- or treat some hooks as post-commit side effects later.

For v1, keeping hooks synchronous and transactionally close to the service lifecycle is probably the simplest model, but we should leave room to split some hook categories later.

## 12. Hook Ownership

Hooks are for extension and decoupled reactions.

They should not replace:

- the core lifecycle contract,
- the framework audit system,
- or primary authorization rules.

In other words:

- framework guarantees stay in the framework,
- hook logic stays as modular extension.

This is a healthy boundary.

## 13. Good Use Cases

Your jot’s examples are strong.

Good hook use cases include:

- applying cross-module derived values,
- enforcing extra validation,
- triggering notifications,
- updating secondary domain state,
- enriching audit or reporting context later.

These are exactly the kinds of things hooks are good at.

## 14. Avoiding Tight Coupling

The biggest value of the hook system is that one app does not need to know the private internals of another app's service layer to react to its lifecycle.

Fleet should not need a compile-time dependency on Accounts business orchestration just to let Accounts react to vehicle saves.

That is the modularity payoff.

## 15. Traceability Challenge

Your jot correctly called out the main downside:

hooks can make it harder to see the full path of execution.

That is real.

Baobab should plan for visibility tools such as:

- hook registration listings,
- dev-mode hook logging,
- event execution traces,
- and perhaps a simple "what hooks fire for this event?" diagnostic view.

This is especially important in a metadata-driven framework where runtime behavior can already feel dynamic.

## 16. Hook Logger and Diagnostics

I agree with your instinct here.

Baobab should eventually provide a development-time hook logger or inspection tool that can show:

- which hooks are registered,
- which event triggered them,
- in what order they ran,
- and whether they succeeded or failed.

Without this, debugging complex module interactions could become painful.

## 17. V1 Scope

For v1, I would keep the hook system focused:

- `@BaobabHook` annotation,
- startup discovery with `BeanPostProcessor`,
- central registry,
- synchronous execution,
- lifecycle integration through `BaseService`,
- basic error handling,
- and dev logging if possible.

That is enough to prove the pattern.

## 18. Key Refinements Over the Original Jot

The original note was very good. The refinements I would keep are:

- keep hooks tightly integrated with the service lifecycle,
- treat synchronous hooks as the default v1 model,
- defer complex conditions and async behavior until later,
- make diagnostics a first-class need,
- and keep framework guarantees separate from extension hooks.

These changes keep the hook system powerful without making it slippery.

## 19. Best Summary

The right mental model is:

Baobab hooks are the modular extension nerves of the framework.

They let one module react to another module's lifecycle through a decentralized, annotation-driven model, while `BaseService` remains the place that decides when those lifecycle events actually fire.
