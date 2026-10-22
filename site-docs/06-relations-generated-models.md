# Relations and Generated Models

Baobab supports two primary relation categories in current app modeling.

## Link field

A link field points to another document by stable document id.

Important rule:

- links are stored on document id, not on document name

Why:

- names can change
- ids do not

## Table field

A table field represents one-to-many child rows.

Example:

- `Project` has a direct link to `Task`
- `Task` has many `SubTaskItem` rows

## Generated model behavior

For a link field, the generated class usually contains:

- the raw linked id property
- an optional linked document property for hydrated access

Example:

```java
private UUID project;
private Project projectDoc;
```

For a table field, the generated class contains:

- a `List<ChildType>`

Example:

```java
private List<SubTaskItem> subTaskItems = new ArrayList<>();
```

## Important boundary

The framework generates the relation plumbing.
Developers should not have to hand-roll relation mechanics that belong to metadata and runtime persistence.

That means:

- child row persistence belongs to the engine
- link resolution belongs to the engine
- relation DDL belongs to the engine

## Fetch behavior

When a document is fetched through the normal Baobab path:

- link ids are available
- child table rows are hydrated
- optional linked document objects can be resolved where the fetch path asks for them

## Database relation model

Baobab currently uses:

- parent document tables like `tabProject`
- child tables like `tabSubTaskItem`
- parent-child linking through stable ids

