# Persistence and Magic Morph

The "magic morph" is Baobab's bidirectional translation between a database row and a strongly-typed Java document.

## The rule

The Java object is the data carrier.
`BaobabDB` is the translator.

That separation is important because it keeps the document model simple while centralizing expensive translation logic.

## Read cycle

When code calls:

```java
Project project = baobabDB.get(Project.class, "Project 2");
```

Baobab:

1. queries the document table
2. maps physical columns to typed properties
3. parses `additional_data`
4. hydrates JSON-backed fields
5. resolves child tables and links when requested
6. returns the typed document

## Write cycle

When code calls:

```java
project.setStatus("Done");
projectService.save(project);
```

Baobab:

1. loads document metadata
2. extracts physical fields for SQL columns
3. extracts JSON-backed fields into `additional_data`
4. persists child table rows
5. writes audit/version state if enabled
6. returns the saved document

## Visual model

```mermaid
flowchart LR
    A["Typed Java document"] --> B["DocumentService"]
    B --> C["BaobabDB split plan"]
    C --> D["Physical columns"]
    C --> E["additional_data JSON payload"]
    C --> F["child tables"]
```

## Three fetch tiers

### Full morph

Use this in normal business logic.

```java
Task task = taskService.getDocument("Task", "TSK-2026-00012").orElseThrow();
```

### Map projection

Use this for fast list APIs or builder tooling.

It avoids full typed hydration when all you need is flat data.

### Single-value fetch

Use this for validations and narrow lookups.

Example:

```java
String status = baobabDB.getValue(definition, "Project 2", "status", String.class);
```

## Raw mode

Baobab intentionally keeps a privileged raw path for expert operators or framework-level internals.

That path is powerful and should be treated as an advanced mode:

- less framework safety
- less lifecycle help
- more direct responsibility on the caller

