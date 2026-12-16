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

## Sign in with Baobab

The portal's sign-in page can send people to Baobab's own page instead of asking for a password. Add a **Connected App** named `Task operations`, type **Browser or mobile**, with the portal's address (`http://127.0.0.1:8080/task-portal/` locally) and every option under **May See**. [`TaskSignInController`](src/main/java/com/baobab/task/portal/TaskSignInController.java) gives the portal the client ID, and the portal SDK does the rest. See [Sign in with Baobab](../../docs/build/single-sign-on.mdx).

## A look to try

[`rebrand/`](src/main/resources/baobab/rebrand/README.md) holds a made-up company's logo, colours and sign-in styles, with a script that puts them on a local server and takes them off again.

## Fill from a link

Picking a task on a `Timesheet` fills its project: the `project` field has `"fetch_from": "task.project"`. See [Fill a field from a link](../../docs/build/relations.mdx#fill-a-field-from-a-link).

## Client script

Client scripts run in Desk forms. The app ships one for `Project` in [`client-scripts/Project.js`](src/main/resources/baobab/client-scripts/Project.js): it fills the form's **Tasks at a glance** HTML field with the project's tasks, read live from the list API. It shows how far the project has come, a count per status that opens the matching tasks, and the tasks that are blocked or overdue:

```js
const mine = ['project', '=', frm.metadata.document_id];
const blocked = await baobab.get_count('Task', [mine, ['status', '=', 'Blocked']]);
const overdue = await baobab.get_list('Task', 5, 0, {
  filters: [mine, ['status', '!=', 'Done'], ['due_date', '<', baobab.today()]],
  order_by: 'due_date'
});
```

The script is added when the app is installed, if `Project` has none yet; edit it in Desk under **Client Scripts** and your changes are kept. Server-side rules still belong in `ProjectDocumentListener` and `ProjectService`; client scripts only shape the form.
