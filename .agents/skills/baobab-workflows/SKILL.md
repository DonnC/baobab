---
name: baobab-workflows
description: Build and explain Baobab approval workflows. Use when adding a workflow file to an app, routing a document through review, committees (2 of 5, all of a role, a share), vetoes, returns for corrections or questions, conditions on amounts, branch or authority rules, My approvals, Baobab.workflow(), /api/workflow, or when explaining to someone how a request gets approved and why it is waiting.
---

# Baobab workflows

Full reference: [docs/build/workflows.mdx](../../../docs/build/workflows.mdx). A workflow is a file in the app; the
framework checks it, runs it and records every decision. Do not build approval stages, counters or status fields by hand.

## Made in Desk

Administrators can make workflows on a running Baobab as Workflow records (Definition = the file's JSON; Status
Draft, Published, Disabled; Retired is set by the server). Publishing checks the definition in full and refuses while
another workflow is published for the document (disable it first; shipped ones too), unless it is published with
`POST /api/workflow/editor/{name}/status` `{"status":"Published","replace":true}`, which disables the other in the
same transaction (Desk's Publish offers this). A published workflow's guided tables cannot change in place (the
save is refused when they compile to something else); Desk's Duplicate, or **Edit a copy** (form and builder, for published, disabled or shipped workflows; POSTs a Draft with the same name, tables and layout), opens a draft. A counted need ("all", "51%")
of an empty role needs one person, so such a step counts as "nobody can decide". People remembered when a step opened stop counting once disabled (`WorkflowPeople.activeOf`); a disabled actor gets no actions ("Your account is disabled, so you cannot decide."); Reassign to someone not active is refused (NOT_ELIGIBLE), and `needed[].who` names reassigned people with their group. Status `why` says when nobody can decide. A record saved while its document had no published workflow joins one on its next status read or action (maker = its owner). A status-only change (Disable, Enable, Publish) compares the old tables with the new, so versions saved by an older editor still disable. `/api/core/document/User/options` leaves out disabled users. Problems shown to people use the editor's words (step, button,
condition); `catalog.validate` keeps the file's words. Published versions never change
and only drafts can be deleted: duplicate to change. A person needs the `workflow` action on the document (Role
Permission `actions`) and rights on Workflow; the document's `allow_workflow` form setting must allow it (default:
app documents yes, framework documents no). A workflow naming a Java rule the server lacks is refused with the rule's
name. The catalog keeps each workspace's workflows in memory until a Workflow record changes.
Guided editor (`editor` = Guided, the default for new ones without a definition): rows in `steps`
(WorkflowEditorStep: step_name, kind Draft/Review/Corrections/Final, outcome Approved/Rejected (required on Final), combine, due, remind_before, escalate_to (a group) or escalate_person (a User id),
overdue_action, editable_fields, help), `approvers`
(WorkflowEditorApprover: step, who `role:X`/`field:x`/`rule:x` (bare = role), person (User link), how_many,
count_rejections, scope (a `WorkflowScope` name)) and `moves` (WorkflowEditorMove: from_steps, to_step, action default
Submit, needs_reason, only_maker, when_field/when_operator/when_value plus `_2` and `_3` (all must hold) or when_rule (a
`WorkflowCondition` name, not with field conditions), check_rule (a `WorkflowCheck` name), after, help) compile into `definition` on each Draft save (`WorkflowEditor`); `route` holds the workflow in plain sentences (`WorkflowWords`: one line per step, buttons indented as "When ..., it moves to ...", then `Check:` lines for warnings). JSON mode
covers nested groups, more than three conditions, numeric `reject_at`, `on_overdue.notify`, non-maker `editable_by` and
`by`; switching to Guided fills the empty tables from the definition at once (`POST /api/workflow/editor/tables`) or names what does not fit and stays on JSON. A button from a draft or corrections state may not lead to a final `approved` state: the parser refuses it and the engine refuses it on older versions, since the maker would approve their own request. A
definition sent alone over REST keeps JSON mode. Max 100 rows per table. The form's dropdowns come from
`GET /api/workflow/editor/options?document=` (document types you may set up, role names capped at 500, fields, app
rules, and `rule_help`: each rule's `label()` and `description()`, defaults on the four rule interfaces). The builder turns a
JSON workflow into rows with `POST /api/workflow/editor/tables` so its cards show every detail. The path a record would
take through a published workflow is `Baobab.workflow().preview(type, values)` (REST `POST /api/workflow/{type}/preview`). Assistant tools:
`workflowSetupOptions` (the same choices) and `workflowDraft` (creates or updates a Guided Draft from rows after the
person confirms; returns the route and problems; never publishes).

## Add one

1. Add no field: the workflow adds `workflow_state` (or its `state_field`) to the document, kept in the record's JSON
   data (no table change), and
   hides it on the form (the banner and buttons show the state); the builder shows it in a locked **Approval** section
   at the top. Design saves drop that section and field, so do
   not add them to the document's files.
2. Write `src/main/resources/baobab/workflows/<name>.workflow.json`: `workflow`, `document`, `states`, `transitions`.
3. Make each approving committee a role in the app's `baobab/roles/`. Approvers need no extra permission: while a step
   waits for them, the record is shared with them.
4. `baobab up`. The server refuses to start and lists every problem when the file is wrong;
   `POST /api/workflow/definitions/validate` checks a file without starting.

## Shape

```json
{ "workflow": "Loan Approval", "document": "LoanApplication", "material_fields": ["amount"],
  "states": [
    { "name": "Draft", "kind": "draft", "editable_by": "maker" },
    { "name": "Credit Committee", "kind": "review", "due": "5d",
      "approvers": { "all_of": [ { "role": "Credit Committee", "need": 2 }, { "role": "Risk Officer" } ] } },
    { "name": "Board", "kind": "review", "due": "5d", "approvers": { "role": "Board", "need": "51%" } },
    { "name": "Corrections", "kind": "corrections", "editable_by": "maker" },
    { "name": "Approved", "kind": "final", "outcome": "approved" }, { "name": "Rejected", "kind": "final", "outcome": "rejected" } ],
  "transitions": [
    { "from": "Draft", "action": "Submit", "to": "Credit Committee" },
    { "from": "Credit Committee", "action": "Approve", "to": "Board", "when": [["amount", ">", 1000000]] },
    { "from": "Credit Committee", "action": "Approve", "to": "Approved" },
    { "from": "Board", "action": "Approve", "to": "Approved" },
    { "from": ["Credit Committee", "Board"], "action": "Return for corrections", "to": "Corrections", "reason": true },
    { "from": "Corrections", "action": "Resubmit", "to": "Credit Committee", "then": "restart" },
    { "from": ["Credit Committee", "Board"], "action": "Reject", "to": "Rejected", "reason": true } ] }
```

- Kinds: `draft`, `review`, `corrections`, `final`. The first state is a draft. Every `final` needs `outcome`
  (`approved` or `rejected`); it is never guessed from the name. Versions published before this load as they did.
- A step lists at most 10 approver lines (`GateEvaluator.MAX_LEAVES`).
- Approver rules: `role`, `user`, `field`, `rule` (Java `WorkflowApprovers`), `manager` (`"maker"` or a person field:
- A `WorkflowApprovers` rule may offer choices: `variants(documentType)` + `approvers(record, variant)`, named `"rule": "name:value"` (e.g. `organization.unit-holders:Review Committee`, `organization.authority:amount`).
  their superior, from User `reports_to` or an app's `WorkflowSuperiors` bean; the optional Organization app supplies one, plus `organization.unit-manager`/`unit-head` approvers and `organization.same-unit`/`unit-and-above` scopes), with `need` (`2`, `"all"`, `"51%"`),
  `reject_at` (`1` veto by default, or `"none"`), `scope` (Java `WorkflowScope`), combined with `all_of` / `any_of`.
  There is no `group` key: a group is a role.
- Deadlines, review states with `due` only: `remind_before` (`"4h"`) and `on_overdue` `{notify: [leaf], escalate_to:
  leaf, action: "<move>", notify_superiors: true}`. `notify_superiors` tells each late named approver's superior
  (`WorkflowSuperiors`), one `baobab.workflow.late` per superior, and notes decision `late`; a notice only. Top-level
  `notify: {on_finish: "everyone"|"maker"}` (default everyone: maker plus everyone who decided since the run started
  hears approved/rejected). Review state `reassign_by: "managers"|"superiors"`: with superiors, the superior of a
  waiting named approver gets Reassign (not Hold), only to someone `WorkflowTeams.inTeam(superior, person)` allows
  (default: their direct reports; Organization adds people in their covered units); nobody is removed. The picker uses
  `GET /api/workflow/{type}/{name}/reassign-to?q=` / `Baobab.workflows().reassignChoices(...)` (team for a superior,
  anyone active for a manager, max 20), filled by `WorkflowTeams.members(superior, limit)`. Every Reassign
  sends `baobab.workflow.reassigned` to the people who were waiting. Escalation lets that pool decide the whole step alone as well; `action` may return or reject, never
  approve, and is recorded as `system`. `WorkflowTimers` sweeps every 5 minutes (`baobab.workflow.timer-cron`), 200
  steps per kind per workspace. It claims each step with a conditional update in its own transaction, then does the
  work in another that locks the request before the step, as actions do. A failure releases the claim for the next
  run, up to 3 runs, then the step stays claimed and an error is logged; held steps wait.
- `applies_when` is checked on create and on every edit of a record not yet in the workflow: the edit that makes it
  match starts it at the first state. Outside its workflow, a record's state field cannot be set. Deleting a draft
  deletes its instance, steps and step pools (decisions stay). Reminders and overdue notices go to the remembered
  people who have not decided, less the maker and excluded people; a role too large to remember is told as a role.
- Several transitions may share an action; the first matching `when` wins and the last has no `when`.
- Returns: `then: "back_to_returner"` (question, comes straight back unless a material field changed) or
  `then: "restart"` (walk every level again).
- Fixed rules: the maker never approves; one person never approves two levels of a revision; review and final states
  lock fields except `editable`, and those only for the step's reviewers (who get edit access to the record at that
  step); the document always records changes and views (no need to set `track_changes`); a normal save cannot change `workflow_state`; a draft-only record may be deleted.
- `"revisable": true` adds **Revise** (in the status's `manage`) on an approved record for people who may edit it: back
  to the first state, new revision, approved version kept in the journey. Default false: approved is final.
- `WORKFLOW_TRANSITIONED` metadata: `workflow_from`, `workflow_to`, `workflow_action`, `workflow_decision`,
  `workflow_outcome` (`approved`/`rejected` once final). Its record is the one after the move, the old record the one before, so `context.became(Stage::isApproved)` / `Baobab.stage(record)` work there. Core documents take a workflow only with `allow_workflow`.

A final state with `"outcome": "approved"` may set `"submits": true` to submit a [final document](../../../docs/build/final-documents.mdx)
when the request ends there; the workflow is the authority, so the last approver needs no submit right. Any other
state with `submits` is refused at publish.

## Code and REST

`Baobab.stage(record)` / `Baobab.stage(type, name)` (REST `GET /api/workflow/{type}/{name}/stage`, web SDK `api.stage`)
returns `Stage`: `isDraft`, `isInReview`, `isReturned`, `isApproved`, `isRejected`, `isSubmitted`, `isCancelled`,
`isAmendment`, `isFinished`, `stateName`. Approved/rejected come from the final state's `outcome`, never its name; use it
instead of comparing state names. `context.became(Stage::isApproved)` in a hook is true only on the save that got there.
No query in hooks (record plus cached definition). Works for documents without a workflow (`progress` none).

`Baobab.workflow()` is `BaobabWorkflows`: `status`, `act`, `journey`, `preview`, `pending`, `pendingCount`, `decided`, `actMany`
(100 at most), `requests`, `definition`, `validate`. `Pending` filters: `of(type)`, `at(state)`, `matching(text)` (title or
name, ignoring case), `overdue()`; REST `/pending?document=&state=&q=&overdue=`. `Task.summary` holds up to three
in-list-view short fields (data, select, link, numbers, dates, check) after field policies; never secret or long text.
`requests(Requests)` (REST `GET /api/workflow/requests?problem=all|held|overdue|with_maker|no_approver&document=`) lists open
requests of types where the user has the `workflow` action; `no_approver` = `GateEvaluator` FAILED with today's role
members filled in (`WorkflowPeople.staffing`), checked on the 500 oldest open steps. Desk: My approvals filter bar and
**Requests in progress** (`/desk/approvals/requests`, Workflows home shortcut). Assistant: `myApprovals(documentType, step,
search)` and `workflowRequests(problem, documentType)`. Manager actions go through `act`: `HOLD` (reason; pauses the step and its
due time), `RELEASE`, `REASSIGN` (`Act.reason(..).to(email).toward(group)`; one place in that group, see Limits). They need
the document's `workflow` action; `status().manage()` lists them. Delegation is the `WorkflowDelegation` document
(delegator, delegate, starts_on, ends_on, document_type, reason, enabled): the delegate decides as the delegator
(`completed_by` = delegator, `acted_by` = delegate; status `my_part` `delegate`, `on_behalf_of`); only managers
(write on Workflow) delegate for others. Notification events `baobab.workflow.waiting|returned|approved|rejected|
reminder|overdue|escalated|held`. REST under `/api/workflow` mirrors it. `act` is the only way the state changes;
send `expected_step` and an `Idempotency-Key`. Hooks: `HookEvent.WORKFLOW_TRANSITION` (sync, may refuse) and
`WORKFLOW_TRANSITIONED`. Errors `BB-70` (not yours), `BB-71` (moved on), `BB-72` (refused), `BB-73` (locked),
`BB-74` (set up wrongly).

Form scripts: `frm.metadata.workflow_status` (null outside a workflow) and `frm.on('workflow', (status, frm) => ...)`,
which runs after the workflow's buttons each time the status loads; act with `frm.call` to
`/api/workflow/{type}/{name}/actions`. Hiding a field is display only; protect values with field permissions.
Portals: `@baobab/web` `workflowStatus`, `workflowAct(doc, name, action, {reason, expectedStep, to, idempotencyKey})`,
`workflowJourney`, `workflowPreview`, `workflowPending`, `workflowDecided`. A delegation with no document covers all of
that person's approvals. Settings › Workflows is a built-in App Home with id `workflows` (`/desk/workflows`).
Visual builder: `/desk/workflows/builder/{name}` (Builder button on the Workflow form) draws the definition top-down
with a line for every button (forward grey, back amber, reject red) and edits only the guided tables of a draft:
drag cards (positions saved in the Workflow's `layout` field, a JSON map of step name to {x, y} that only the builder
reads; Tidy up clears it), drag between cards to add a button, select a line to edit or delete it, undo/redo. `POST /api/workflow/editor/compile` takes the tables (or a `definition` to read) and returns
`definition`, `lines` (from, action, to, decision approve|return|reject|move, when, reason, by), `problems` (block),
`warnings` ({step, message}; never block: unreached step, no buttons, review without reject/return, reviewer
reject/return without reason, review without due, nothing ends approved) and `words` ({name, kind, says, moves[{action,
to, decision, says}]}); it saves nothing. The builder's `layout` is `{steps: {name: {x,y}}, lines: {"from|action|to":
{points, source, target}}}`: bends made by dragging any part of a line (or its label), chosen card sides; dragging a line end onto another card changes the move.

## Explaining a workflow to people

Answer in plain words from the file and the record, never from guesses: which levels exist, who approves each and how
many, what amount or field changes the route, what a return does, and why a record waits ("Credit Committee: 1 of 2
approved, waiting 3 days; Risk Officer not yet"). Use `workflowRecord` for one record and `workflowPreview` for "who
would approve X". Name people only when the reader may see them.

## Limits

One workflow per document type; records made before it was added stay outside it. My approvals reads open steps 200 at
a time until the page is full, at most 5,000 per request; `pendingCount()` is `Count(count, more)`, counting to 500.
`actMany` takes name → step seen (`Task.step`) and skips records that moved on; Hold/Release/Reassign are refused in
bulk; the list form uses `Act.expectedStep()` for every name. An `Idempotency-Key` belongs to the person who sent it
(stored hashed with their email) and is looked up under the request's lock; one reused for another record, action,
step or reason is refused. Reassign (`Act.to(email).toward(group)`, REST `to` and `group`, the group's index in
`Status.needed`) gives the person one place in that group: they count as a member, the group's need is unchanged (a
counted pool is still out of its original size) and other groups still decide; a single-group step needs no group.
Past 5,000 candidates a pending page can come back short; `pendingCount().more()` says so. Moves sharing a button must agree on
`reason`; `then: "back_to_returner"` only works on a return (a warning says so elsewhere). `"all"` and shares refuse roles above 1,000 members. Deadlines may fire up to 5 minutes late. A delegate covers at most
20 people; 500 active delegations per workspace.

Row dialogs of the guided tables group their settings: Steps (main; Approval for review steps; Time limit, folded),
Approvers (main; If someone rejects, folded), Moves (Request is at, Request moves to, Button, Ask for a reason; then
folded Who sees this button, Only when, After a return, Hint). A late step is always recorded: Workflow Step
`overdue_at`, a Workflow Action with decision `overdue`; an escalation adds a Workflow Step Pool row and an `escalate`
action, and shares the request with that person or role while they may decide.
Approver rows pick `who_type` (Role, Person, Field on the request, Manager, App rule) then `who_role`, `person`,
`who_field`, `who_manager` or `who_rule`; step rows do the same for escalation with `escalate_type` and `escalate_*`.
On save the server keeps them in step with `who` / `escalate_to` (`kind:value`), which the builder, REST and the
assistant may send instead. A new Workflow form offers Start in builder (name, document, approving role -> starter
draft). Shipped definitions are stored indented for the code editor; the checksum stays the file's.
