# baobab-task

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

## Client script

Client scripts run in Desk forms. This example for `Project` adds an intro to saved projects and locks the name once a project is done:

```js
frm.on('refresh', (_value, frm) => {
  if (frm.is_new()) return;
  frm.set_intro('Track tasks for this project in the Task Operations portal.', 'blue');
});

frm.on('status', (value, frm) => {
  frm.set_intro(`Project status changed to ${value}.`, value === 'Done' ? 'green' : 'blue');
  frm.set_df_property('project_name', 'read_only', value === 'Done' ? 1 : 0);
});
```

Add it from Desk under **Client Script** for the `Project` document. Server-side rules still belong in `ProjectDocumentListener` and `ProjectService`; client scripts only shape the form.
