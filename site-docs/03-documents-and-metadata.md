# Documents and Metadata

Every business entity in Baobab is modeled as a document.

Examples:

- `User`
- `Project`
- `Task`
- `Loan`
- `Comment`
- `File`

## What defines a document

A normal document has two persisted definitions.

### 1. Metadata contract

Stored as `.bresource.json`.

This defines:

- document name
- table name
- module
- tenant scope
- naming strategy
- field definitions
- storage strategy per field
- relation options

Example:

```json
{
  "resource_name": "Project",
  "module": "task",
  "table_name": "tabProject",
  "tenant_scoped": true,
  "autoname": "field:project_name",
  "fields": [
    {
      "fieldname": "project_name",
      "fieldtype": "data",
      "storage": "physical"
    },
    {
      "fieldname": "description",
      "fieldtype": "text",
      "storage": "jsonb"
    }
  ]
}
```

### 2. Authoring schema

Stored as `.document.json`.

This is the desk-facing form authoring payload, usually Vant-oriented JSON with Baobab metadata sections embedded.

This defines:

- form layout
- sections and columns
- field presentation
- options
- dependencies
- metadata used for authoring/runtime alignment

## Generated Java model

Baobab generates:

- a private generated class like `_Project`
- a public extension class like `Project`
- optionally a service scaffold when document scaffolding is requested

The private class owns generated field accessors.
The public class is where developers add custom behavior when needed.

## Core documents

Core documents are first-class framework documents.

Examples include:

- `User`
- `Comment`
- `Version`
- `File`
- `InstalledApp`
- `BackgroundJob`

These should be identifiable as core documents in metadata and treated as framework-owned in normal runtime editing flows.

Core services should also carry framework business logic where that logic is intrinsic to the document itself.

Current examples:

- `UserService` normalizes email, display name, enabled state, and user status
- `CommentService` validates reference and content fields
- `FileService` validates attachment metadata and storage fields
- `ClientScriptService` validates target document, script body, and default version/enabled state

## Virtual documents

Baobab also supports the idea of a virtual document.

A virtual document means:

- the document still participates in Baobab contracts
- the desk can still understand it
- hooks can still run
- but the developer can route persistence somewhere else

Examples:

- MongoDB
- another PostgreSQL schema
- a third-party service
- a banking core system

At runtime, this is expressed through a persistence adapter instead of forcing every document through the framework JDBC path.
