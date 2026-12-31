# Task

Projects, tasks, sub tasks and timesheets: a small app that uses Baobab the way a real one would. Read it to see where things go, and copy what you need.

Install it with `baobab app install baobab-apps/baobab-task`.

## Fill it with sample records

Task ships sample records to look around with: 16 project categories in a tree, 6 projects, 25 tasks, 5 timesheets and 6 comments. They load only when you ask:

```bash
baobab app install baobab-apps/baobab-task --sample-data   # first install
baobab app install task --sample-data                      # already installed: ask for them now
baobab up                                                  # they load as the server starts
```

Without `--sample-data` the command asks on a terminal; `--no-sample-data` skips them. Each record loads once into each workspace: a later version of Task adds only its new sample records, and records you edited or deleted are left alone. Dates are relative to the day they load. The records are in [`sample/task.json`](src/main/resources/baobab/data/sample/task.json); `baobab app export-data task` writes your own records there.

## Where to look

| To see | Open |
| --- | --- |
| Documents designed in Desk, and the Java classes generated from them | [`baobab/authoring`](src/main/resources/baobab/authoring), [`document`](src/main/java/com/baobab/task/document) |
| A field filled from a link | `project` on Timesheet: `"fetch_from": "task.project"` |
| Defaults and rules checked on every save | [`TaskDocumentListener`](src/main/java/com/baobab/task/hooks/TaskDocumentListener.java), [`ProjectDocumentListener`](src/main/java/com/baobab/task/hooks/ProjectDocumentListener.java), [`TimesheetHooks`](src/main/java/com/baobab/task/hooks/TimesheetHooks.java) |
| Error codes of its own | [`TaskErrors`](src/main/java/com/baobab/task/hooks/TaskErrors.java) |
| Actions on a record, with a permission of their own | `activate` in [`ProjectService`](src/main/java/com/baobab/task/service/ProjectService.java), `complete` in [`TaskService`](src/main/java/com/baobab/task/service/TaskService.java) |
| A role that comes with the app | [`project-lead.role.json`](src/main/resources/baobab/roles/project-lead.role.json) |
| A part in one record, instead of a role | A project's **Sponsor** may activate that project only: [`Project.relations.json`](src/main/resources/baobab/relations/Project.relations.json), kept in step with the Sponsor field by [`ProjectSponsor`](src/main/java/com/baobab/task/hooks/ProjectSponsor.java) |
| A check on one record before a method runs | `@BaobabCan` on `progress` in [`ProjectService`](src/main/java/com/baobab/task/service/ProjectService.java) |
| Totals counted in the database, two at once | `progress` in [`ProjectService`](src/main/java/com/baobab/task/service/ProjectService.java): `Baobab.query(...).groupBy(...).count(...)` in an `Baobab.async().group()` |
| A PDF made after the save and attached to the record | [`ProjectBriefs`](src/main/java/com/baobab/task/service/ProjectBriefs.java) prints the [Project brief](src/main/resources/baobab/print-layouts/project-brief.printlayout.json) layout, with the letterhead and a QR code, and stores it with `Baobab.files()` |
| Print layouts | [`print-layouts`](src/main/resources/baobab/print-layouts): a timesheet slip and the project brief |
| Reports that come with the app | [`reports`](src/main/resources/baobab/reports) |
| A Help tab on a form | the Project form's last tab, in [`Project.document.json`](src/main/resources/baobab/authoring/Project.document.json) |
| Notifications people can mute and administrators can reword | [`TaskNotifications`](src/main/java/com/baobab/task/notification/TaskNotifications.java), sent from [`TaskHooks`](src/main/java/com/baobab/task/hooks/TaskHooks.java) and, to the sponsor on activation, from [`ProjectService`](src/main/java/com/baobab/task/service/ProjectService.java) |
| A pop-up with a button, sent when something happens | Activating a project pops up "You're on …" with an **Open project** button for everyone with a task on it: `.dialog(...).action(...)` in [`ProjectService.activate`](src/main/java/com/baobab/task/service/ProjectService.java) |
| Work on a schedule, done in batches | [`TaskReminders`](src/main/java/com/baobab/task/job/TaskReminders.java): each morning a batch reminds people of overdue tasks a page at a time, and carries on after a restart |
| Steps in a record's timeline | `recordCompletion` in [`TaskHooks`](src/main/java/com/baobab/task/hooks/TaskHooks.java) |
| Live updates to open screens | [`ProjectHooks`](src/main/java/com/baobab/task/hooks/ProjectHooks.java) |
| Something the assistant can look up, and something it can do | [`TaskTools`](src/main/java/com/baobab/task/assistant/TaskTools.java) (task totals, one project's progress), `complete` in [`TaskService`](src/main/java/com/baobab/task/service/TaskService.java) |
| SQL that keeps to what the user may read | [`TaskPortalReadModel`](src/main/java/com/baobab/task/portal/TaskPortalReadModel.java) |
| A frontend of its own | [`portals/operations`](portals/operations/README.md) |
| A page built in Desk | [`task-operations-overview`](src/main/resources/baobab/web-pages/task-operations-overview.webpage.json) |
| A form script | [`Project.js`](src/main/resources/baobab/client-scripts/Project.js) |
| An approval workflow | [`timesheet-approval.workflow.json`](src/main/resources/baobab/workflows/timesheet-approval.workflow.json) |
| Workflow rules in Java | [`TimesheetHoursCheck`](src/main/java/com/baobab/task/workflow/TimesheetHoursCheck.java) refuses Submit without sensible hours; [`TimesheetOvertime`](src/main/java/com/baobab/task/workflow/TimesheetOvertime.java) sends days over 10 hours to Overtime Review |
| A method's answer shared by every reader, dropped when it goes stale | `@BaobabCached` on `progress` in [`ProjectService`](src/main/java/com/baobab/task/service/ProjectService.java), after its `@BaobabCan` check; [`ProjectProgress`](src/main/java/com/baobab/task/live/ProjectProgress.java) drops a project's entry when its tasks or hours change |
| Events no server may miss, handled once | `Baobab.streams()` in [`TaskActivity`](src/main/java/com/baobab/task/live/TaskActivity.java) (each change to a project's work) and `@BaobabOnStream` in [`ProjectProgress`](src/main/java/com/baobab/task/live/ProjectProgress.java) |
| A burst of the same work done once | `Baobab.coalesce(...)` in [`ProjectProgress`](src/main/java/com/baobab/task/live/ProjectProgress.java): 500 tasks finished at once refresh a project's progress about twice |
| A top list and a count of different people | `Baobab.rankings(...)` (tasks finished per person this month) and `Baobab.uniques(...)` (people working today and this week) in [`TaskActivity`](src/main/java/com/baobab/task/live/TaskActivity.java), served by [`TaskTeamController`](src/main/java/com/baobab/task/portal/TaskTeamController.java) at `GET /api/task/portal/team` with `@BaobabRateLimit` |
| Direct Redis in the app's own keys | `Baobab.redis("task")` in [`TaskActivity`](src/main/java/com/baobab/task/live/TaskActivity.java): one hash of who last worked on each project and when, served at `GET /api/task/portal/projects/{name}/last-worked` |
| Per-person numbers cached until anything changes | `@BaobabCached(scope = USER)` on `overview` in [`TaskPortalReadModel`](src/main/java/com/baobab/task/portal/TaskPortalReadModel.java), keyed by the Task and Project change counts from `Baobab.counters()` |
| Sample records | [`sample/task.json`](src/main/resources/baobab/data/sample/task.json) |
| Tests | [`src/test`](src/test/java/com/baobab/task), such as [`ProjectSponsorTest`](src/test/java/com/baobab/task/project/ProjectSponsorTest.java) through the real API, and the portal's unit and browser tests |

Bots have [examples of their own](../python-rpa-selenium/README.md).

## Sign in with Baobab

The portal's sign-in page can send people to Baobab's own page instead of asking for a password. Add a **Connected App** named `Task operations`, type **Browser or mobile**, with the portal's address (`http://127.0.0.1:8080/task-portal/` locally) and every option under **May See**. [`TaskSignInController`](src/main/java/com/baobab/task/portal/TaskSignInController.java) gives the portal the client ID, and `@baobab/web` does the rest. See [Sign in with Baobab](../../docs/build/single-sign-on.mdx).

## A look to try

[`rebrand/`](src/main/resources/baobab/rebrand/README.md) holds a made-up company's logo, colours and sign-in styles, with a script that puts them on a local server and takes them off again.

## The form script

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
