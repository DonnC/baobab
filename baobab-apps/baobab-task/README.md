# baobab-task


```
to show the links or db relations part on a document. Kindly use the example task app we have to include these
1. assume a project has a direct Task to it
2. a task has many sub task items

I need to see how the core generates this and makes use of this. Also give realistic logic in project and task services and also a realistic hook along these lines.
Also add example logic where, a service/hook adds a comment to a project and or add a file to a task.
```

`baobab-task` is the reference example of what a real Baobab app should look like during v1:

- metadata in `src/main/resources/baobab/metadata`
- generated private documents in `document/_*.java`
- developer-owned public documents in `document/*.java`
- typed services in `service/`
- structured document lifecycle listeners in `hooks/`
- annotation-driven extension hooks in `hooks/`

The hook examples intentionally show both supported styles:

- core blocking document lifecycle logic with shared-state handoff:
  `ProjectDocumentListener` and `TaskDocumentListener`
- sync validation extension hook: `TimesheetHooks`
- async fire-and-forget extension hooks: `TaskHooks` and `ProjectHooks`

In this sample:

- the document listeners own lifecycle defaults, relation-aware validation, and cross-phase shared state
- the annotated hooks stay as lighter extension points for notifications and tenant activity
- child table rows are manipulated directly through the generated relation list on the document, not through document helper methods
