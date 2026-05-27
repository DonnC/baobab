# Task Proof of Concept Flow

This document describes the first end-to-end Baobab proof of concept using a `Task` resource. The point of this exercise is not that Task is a complex business object. The point is that it is simple enough to validate the entire architecture without hiding mistakes behind domain complexity.

This proof of concept should be read with one architectural rule in mind:

`Task` is not merely a backend entity. It is a document definition whose natural source is a form-driven authoring model powered by Vant.

## Why `Task` Is the Right First Resource

`Task` is a good first BResource because:

- everyone understands what it is,
- it needs both simple and slightly richer fields,
- it can demonstrate naming, persistence, lifecycle, and status changes,
- and it is small enough to reason about clearly.

If Baobab cannot model `Task` cleanly, it is not ready for `Loan`, `Vehicle`, or other more sensitive resources.

## What the First `Task` Should Prove

The first proof of concept should validate that Baobab can:

1. define a resource in metadata,
2. generate the backend shape of that resource,
3. provision the database shape for that resource,
4. save and query records with tenant isolation,
5. support handwritten business logic without generator conflicts.

That is enough to prove the kernel direction.

It should also validate that the way `Task` is described conceptually fits the future Vant-powered authoring experience.

## Suggested First `Task` Shape

The first `Task` resource should stay intentionally simple.

Suggested core fields:

- `subject`
- `description`
- `status`
- `priority`
- `due_date`
- `assigned_to`

Suggested system behavior:

- UUID `id`
- business `name`
- `tenant_id`
- `owner`
- created and modified audit fields
- `additional_data` for future optional fields

This is enough to test both physical and dynamic storage patterns.

## Recommended Persistence Strategy for `Task`

For the first proof of concept, these fields should probably be physical columns:

- `id`
- `name`
- `tenant_id`
- `owner`
- `subject`
- `status`
- `priority`
- `due_date`
- created and modified timestamps

These fields can start as dynamic or lower-priority examples if needed:

- `description`
- `assigned_to`
- future custom fields

The exact split is adjustable, but the point is to prove the hybrid model, not to maximize dynamism on day one.

## Conceptual Metadata for `Task`

The `Task` metadata definition should answer the following:

- resource name: `Task`
- module: `baobab-task`
- database table: `tabTask`
- naming rule: for example `TSK-.YYYY.-.#####`
- tenant scoped: yes
- physical fields: explicitly listed
- dynamic fields: implicitly stored in `additional_data`
- service class intent: enabled
- hooks: allowed

This is the smallest useful metadata contract for a proof of concept.

## End-to-End Lifecycle

### Step 1: Define the Resource

The `Task` resource is defined in metadata, likely in a JSON file within the app module for the earliest proof of concept.

At this point Baobab should be able to answer:

- what a Task is,
- which fields it has,
- how it is named,
- how it is stored.

Long term, this same definition should be creatable through a Vant-powered authoring form rather than handwritten directly.

### Step 2: Load Metadata Into the Registry

At server startup, the metadata service loads the `Task` definition into the runtime registry.

Now the framework knows that `Task` is an installed resource.

### Step 3: Generate Framework-Owned Artifacts

The generator uses the `Task` metadata to produce:

- `_Task.java`
- `Task.java` scaffold if it does not already exist
- `TaskService.java` scaffold if part of the chosen pattern
- a schema change artifact such as a Liquibase changelog

The key rule is that generated files may be replaced, but developer-owned files may not be overwritten once created.

### Step 4: Align the Database Schema

The migration layer creates or updates `tabTask` according to the approved metadata and generation output.

At minimum, the table should end up with:

- core system columns,
- the chosen physical Task fields,
- `additional_data` as JSONB.

### Step 5: Create a Task Through the Service Layer

A create operation enters through the framework service layer.

The lifecycle should look something like:

1. instantiate or map the resource,
2. resolve tenant context,
3. assign name if missing,
4. validate required fields,
5. invoke before-save hooks,
6. persist via `BaobabDB`,
7. invoke after-save hooks,
8. return the saved resource.

This is the first place where the architecture becomes real.

### Step 6: Query Tasks Safely

A query for Tasks should go through `BaobabDB`, and tenant filtering should happen automatically.

This proves a key promise of Baobab:

The framework, not the app developer, is responsible for baseline tenant isolation.

### Step 7: Extend Task Without Breaking Generation

The developer should be able to add handwritten behavior in the public `Task` or `TaskService` layer without generator collisions.

That proves the generation-extension model is working as intended.

## Suggested First Business Rules for `Task`

The first proof of concept should include a few light business rules, just enough to test lifecycle behavior:

- `subject` is required,
- `status` defaults to `Open`,
- `priority` defaults to `Medium`,
- closed tasks cannot be edited except by an explicit rule later,
- due date cannot be in an invalid format or state.

These are simple, but they force the framework to behave like a real business platform rather than a dumb CRUD demo.

## Suggested Hooks for the Proof of Concept

Even if the hook engine is not fully built yet, it is useful to model the intended hook points for `Task`:

- `Task.before_save`
- `Task.after_save`
- `Task.before_delete`
- `Task.after_delete`

This helps us define the lifecycle early, even if only one or two hook points are implemented first.

## What We Should Learn From the Task POC

If the `Task` proof of concept works, we should learn:

- whether the metadata structure is expressive enough,
- whether the generated and handwritten ownership model is practical,
- whether `BaobabDB` is a strong enough persistence base,
- whether naming fits naturally into the save lifecycle,
- whether the hybrid storage model feels workable.

If it feels awkward at the `Task` level, we should adjust here before taking on more complex resources.

## What the Task POC Should Not Try to Prove Yet

To keep the experiment clean, the first `Task` flow should not try to prove everything.

It should avoid:

- full Studio UI authoring,
- runtime hot recompilation,
- advanced permissions,
- distributed events,
- multi-step workflow engines,
- highly dynamic production schema mutation.

Those are important later, but they are not needed to validate the kernel.

However, one thing the POC should keep in view from day one is compatibility with the Vant-as-source model. Even if the first artifact is a JSON file, the schema should feel like something Vant could naturally author and maintain.

## Definition of Done for the First POC

The first `Task` proof of concept is successful when:

1. a `Task` definition exists in metadata,
2. framework artifacts can be generated from it,
3. a `tabTask` table can be aligned from that definition,
4. a `Task` can be created and retrieved through framework services,
5. tenancy is enforced automatically,
6. developer-owned extensions remain safe from regeneration.

At that point, Baobab stops being only an idea and starts becoming a real platform foundation.
