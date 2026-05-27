# Baobab Resource Schema

This document defines the intended shape of a **BResource** as authored data in Baobab.

It builds on earlier JSON-based thinking, but it is adapted to the newer Vant-powered model. That means this document is not saying "Baobab is just a JSON file format." It is saying:

- the resource definition is the source,
- Vant is the authoring layer for that definition,
- and JSON is one practical serialized representation of that authored structure.

## 1. Purpose

A BResource schema must describe enough information for Baobab to:

- understand the business object,
- generate backend artifacts,
- decide how fields are stored,
- enforce permissions,
- render UI meaningfully,
- and plan migrations safely.

If a resource definition does not support those outcomes, it is too weak.

## 2. Core Principle

The BResource definition is the primary source of business structure.

From that definition, Baobab should be able to derive:

- Java generation artifacts,
- database structure,
- API behavior,
- security behavior,
- and UI rendering intent.

This is why the schema matters so much. It is not a side configuration file. It is the contract between Vant authoring and Baobab runtime.

## 3. What a BResource Must Describe

At minimum, every BResource definition should answer these questions:

- What is the resource called?
- Which app or module owns it?
- Is it tenant-scoped?
- How is its business name generated?
- What fields does it have?
- Which fields are physical columns?
- Which fields are dynamic and stored in JSONB?
- How should it appear in forms and list views?
- What permissions apply?
- What generated artifacts should exist?

That is the baseline.

## 4. Three Layers of the Resource Definition

To avoid confusion, it helps to distinguish three related but different layers.

### Layer A: Authored Resource Definition

This is the conceptual business definition created through Vant-powered authoring forms.

Examples:

- creating a new module,
- defining a new `Vehicle` resource,
- adding fields,
- configuring list columns,
- setting naming rules,
- choosing permissions.

This is the real source layer.

### Layer B: Serialized Resource Payload

This is the machine-readable stored form of the resource definition.

Examples:

- JSON stored in `baobab_metadata`,
- JSON bundled in a module during early development,
- exported metadata snapshots.

This layer is important, but it is downstream of the authored definition conceptually.

### Layer C: Derived Runtime Artifacts

These are generated or interpreted outputs created from the resource definition.

Examples:

- `_Vehicle.java`,
- `Vehicle.java` scaffold,
- `VehicleService.java` scaffold,
- Liquibase changelog,
- REST resource exposure,
- rendered form layout,
- rendered list view configuration.

This layer must never be confused with the source layer.

## 5. Recommended Top-Level Resource Shape

A BResource should probably be organized into a few major sections:

- identity,
- ownership,
- naming,
- storage,
- fields,
- layout,
- permissions,
- generation,
- runtime behavior.

This is more expressive and future-friendly than a flat ad hoc JSON structure.

## 6. Suggested Top-Level Attributes

The exact names can still change, but the meaning should stay close to this.

### Identity

- `resource_name`
- `resource_label`
- `resource_type`

Recommended meaning:

- `resource_name`: stable internal name, for example `Vehicle`
- `resource_label`: human-friendly display label, for example `Vehicle`
- `resource_type`: optional classification such as `document`, `child_table`, or another future type

### Ownership

- `module`
- `app`
- `package_name`

Recommended meaning:

- `module`: the logical business module, for example `fleet`
- `app`: the owning app package or manifest identity
- `package_name`: Java package base for generated code if needed

### Naming

- `autoname`
- `name_field`

Recommended meaning:

- `autoname`: naming expression such as `VHL-.YYYY.-.#####`
- `name_field`: optional flag or field reference if some resources ever use field-based naming

### Storage

- `table_name`
- `tenant_scoped`
- `additional_data_enabled`

Recommended meaning:

- `table_name`: explicit backing table such as `tabVehicle`
- `tenant_scoped`: whether tenant isolation applies
- `additional_data_enabled`: whether JSONB dynamic storage is enabled

### Fields

- `fields`

This is the heart of the schema and should contain ordered field definitions.

### Layout

- `form_layout`
- `list_layout`

These should describe UI intent, not pixel-perfect frontend implementation.

### Permissions

- `permissions`

This should capture role-based access intent at the resource level.

### Generation

- `generation`

This should capture generation preferences such as whether to scaffold public model and service files.

### Runtime Behavior

- `hooks_enabled`
- `exposed_methods`
- `lifecycle`

These can begin lightly and expand later.

## 7. Field Definition Shape

Each field should be a structured object with a stable identity.

The important refinement I would add to the older model is this:

We should not rely only on `fieldname` as both identity and display concept. A field needs a stable internal identity so changes like rename can be detected safely later.

Suggested field attributes:

- `field_id`
- `fieldname`
- `label`
- `fieldtype`
- `storage`
- `required`
- `default_value`
- `options`
- `description`
- `in_list_view`
- `in_standard_filter`
- `read_only`
- `hidden`
- `unique`
- `indexed`

Recommended meaning:

- `field_id`: stable internal identifier used for migration diffing
- `fieldname`: runtime property and logical field name
- `label`: UI label
- `fieldtype`: Data, Select, Link, Int, Date, Currency, etc.
- `storage`: `physical` or `jsonb`
- `required`: mandatory flag
- `default_value`: default value if any
- `options`: select choices, link target, or field-specific configuration
- `description`: help or inline guidance
- `in_list_view`: show in list/grid
- `in_standard_filter`: available as common filter
- `read_only`: not editable in normal flows
- `hidden`: UI visibility flag
- `unique`: uniqueness intent
- `indexed`: indexing intent for physical fields

This is a better long-term foundation than a smaller shape because it helps generation, migration, and UI interpretation all at once.

## 8. Layout and Form Structure

Since Baobab is powered by Vant, the UI side of the schema should not be treated as an afterthought.

The older idea of section breaks and column breaks is still useful, but I would evolve it into more explicit layout metadata.

Possible layout concepts:

- sections,
- columns,
- tabs,
- cards,
- field ordering,
- list view columns,
- search fields,
- quick filters.

Important principle:

The resource schema should describe form intent in a structured way, but not embed raw frontend component implementation details unless necessary.

In other words, it should say:

- this field appears in the header,
- this field belongs in the details section,
- these fields appear in the list view,

rather than hardcoding presentation too deeply too early.

## 9. Permissions Shape

The older permissions example is still useful and should likely remain close to that pattern.

A resource-level permission entry should probably include:

- `role`
- `read`
- `create`
- `write`
- `delete`
- `submit`
- `cancel`
- `amend`
- `execute`

Not every action has to be active in v1, but the schema should be able to grow into this.

Later, field-level permissions may also become necessary, but resource-level RBAC is the cleaner starting point.

## 10. Generation Shape

Because Baobab generates code, it helps to let the resource definition express generation intent explicitly.

Possible generation settings:

- `generate_private_model`
- `scaffold_public_model`
- `scaffold_service`
- `generate_changelog`
- `generate_rest_resource`

These may default to true in many cases, but making them explicit gives the framework more clarity.

## 11. Storage Rules

One of the most important parts of the schema is how it communicates storage strategy.

The older note implied that fields exist and then the system figures it out. I think we should be more explicit.

Each field should either:

- declare `storage: physical`,
- declare `storage: jsonb`,
- or follow a defaulting rule defined by the framework.

Recommended v1 rule:

- system fields are always physical,
- important business fields should usually be marked physical,
- custom or low-risk fields can default to JSONB.

This makes migrations more predictable.

## 12. Example Conceptual Resource Shape

This is not final, but it reflects the direction more cleanly than the older flat example.

```json
{
  "resource_name": "Vehicle",
  "resource_label": "Vehicle",
  "resource_type": "document",
  "app": "baobab-fleet",
  "module": "fleet",
  "package_name": "com.baobab.fleet",
  "autoname": "VHL-.YYYY.-.#####",
  "table_name": "tabVehicle",
  "tenant_scoped": true,
  "additional_data_enabled": true,
  "fields": [
    {
      "field_id": "vehicle-license-plate",
      "fieldname": "license_plate",
      "label": "License Plate",
      "fieldtype": "Data",
      "storage": "physical",
      "required": true,
      "unique": true,
      "indexed": true,
      "in_list_view": true
    },
    {
      "field_id": "vehicle-model",
      "fieldname": "model",
      "label": "Model",
      "fieldtype": "Data",
      "storage": "physical",
      "in_list_view": true
    },
    {
      "field_id": "vehicle-fuel-type",
      "fieldname": "fuel_type",
      "label": "Fuel Type",
      "fieldtype": "Select",
      "storage": "jsonb",
      "options": ["Petrol", "Diesel", "Hybrid", "Electric"]
    },
    {
      "field_id": "vehicle-odometer",
      "fieldname": "odometer",
      "label": "Odometer (km)",
      "fieldtype": "Int",
      "storage": "physical"
    },
    {
      "field_id": "vehicle-status",
      "fieldname": "status",
      "label": "Status",
      "fieldtype": "Select",
      "storage": "physical",
      "options": ["Active", "In Shop", "Retired"],
      "in_list_view": true
    },
    {
      "field_id": "vehicle-assigned-driver",
      "fieldname": "assigned_driver",
      "label": "Assigned Driver",
      "fieldtype": "Link",
      "storage": "jsonb",
      "options": {
        "target_resource": "Driver"
      }
    }
  ],
  "list_layout": {
    "columns": ["license_plate", "model", "status"]
  },
  "permissions": [
    {
      "role": "Fleet Manager",
      "read": true,
      "create": true,
      "write": true,
      "delete": true
    }
  ],
  "generation": {
    "generate_private_model": true,
    "scaffold_public_model": true,
    "scaffold_service": true,
    "generate_changelog": true
  }
}
```

## 13. Important Refinements Over the Older Idea

The earlier jot was useful, but I would refine it in these ways:

- prefer `resource_name` or a similarly explicit top-level name instead of only `name`,
- treat Java class names as derived where possible rather than core source metadata,
- use stable `field_id` values so rename and migration are safer,
- make field storage strategy explicit,
- separate layout metadata from field definitions more cleanly,
- treat JSON as a serialization format, not the entire authoring philosophy,
- and keep Vant authoring central to how this data is created.

These changes make the schema stronger for generation, migration, and UI interpretation.

## 14. What Should Be Derived Rather Than Authored

Some things probably should not be first-class source metadata unless we truly need them.

Likely derived values:

- `java_class_name`
- generated file paths
- exact package path of generated private model
- exact service class names
- standard REST endpoint shapes

Those things are usually better derived from app, module, and resource identity.

This reduces duplication and inconsistency.

## 15. Storage and Synchronization

The older note said the metadata is persisted in `baobab_metadata` and then generation and migration happen when it changes. That direction still fits, but I would phrase it more carefully now:

1. a Vant-powered authoring flow creates or updates the BResource definition,
2. the serialized resource payload is stored in the metadata store,
3. Baobab detects the delta from the previous definition,
4. code generation and migration planning are triggered,
5. the runtime registry is updated once the change is valid and approved according to environment policy.

This aligns better with the rest of the architecture docs.

## 16. Best Summary

The right mental model is:

- a BResource is a structured business definition,
- Vant is the authoring layer for that definition,
- JSON is one storage and transport format for it,
- and Baobab uses it to generate code, drive UI, enforce permissions, and plan persistence.

That is the direction we should keep refining.
