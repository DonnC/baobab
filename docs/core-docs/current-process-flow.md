**DB Report**
Below is the current v1 reality of what is saved where, with realistic examples and exact table names.

**1. App Definitions**
These are not currently saved in the database.

Current source:
- `baobab-app.json` files on classpath
- loaded at startup into an in-memory app registry

Example file:
- [baobab-task/src/main/resources/baobab-app.json](/C:/Users/DEVELOPER/Documents/Personal/Personal/Projects/baobab/baobab-apps/baobab-task/src/main/resources/baobab-app.json)

Example data:
```json
{
  "app_id": "task",
  "app_name": "baobab-task",
  "artifact_id": "baobab-task",
  "enabled": true
}
```

Database table name:
- none currently

Runtime storage:
- in-memory registry only

**2. Document Metadata Definitions**
These are also not currently saved in the database.

Current source:
- `baobab/metadata/*.bresource.json`
- loaded at startup into `BResourceRegistry`

Examples:
- [Task.bresource.json](/C:/Users/DEVELOPER/Documents/Personal/Personal/Projects/baobab/baobab-apps/baobab-task/src/main/resources/baobab/metadata/Task.bresource.json)
- [Comment.bresource.json](/C:/Users/DEVELOPER/Documents/Personal/Personal/Projects/baobab/baobab-core/src/main/resources/baobab/metadata/Comment.bresource.json)
- [Version.bresource.json](/C:/Users/DEVELOPER/Documents/Personal/Personal/Projects/baobab/baobab-core/src/main/resources/baobab/metadata/Version.bresource.json)

Example metadata:
```json
{
  "resource_name": "Task",
  "table_name": "tabTask",
  "tenant_scoped": true,
  "track_changes": false,
  "fields": [
    { "fieldname": "subject", "storage": "physical" },
    { "fieldname": "description", "storage": "jsonb" }
  ]
}
```

Database table name:
- none currently

Runtime storage:
- in-memory registry only

**3. Layout / Form Structure**
Current v1 state:
- not stored in the database
- not yet modeled as a DB-backed layout document in this repo
- represented indirectly through authored metadata and future Vant-facing design

Database table name:
- none currently

**4. Hook Definitions**
Current v1 state:
- not stored in the database
- discovered from Spring beans and annotations at startup
- registered into `HookManager` in memory

Examples:
- [TaskHooks.java](/C:/Users/DEVELOPER/Documents/Personal/Personal/Projects/baobab/baobab-apps/baobab-task/src/main/java/com/baobab/task/hooks/TaskHooks.java)
- [TimesheetHooks.java](/C:/Users/DEVELOPER/Documents/Personal/Personal/Projects/baobab/baobab-apps/baobab-task/src/main/java/com/baobab/task/hooks/TimesheetHooks.java)

Database table name:
- none currently

Runtime storage:
- in-memory hook registry only

**5. Normal Document Records**
These are saved in real document tables.

Examples in the task app:
- `Task` -> `tabTask`
- `Project` -> `tabProject`
- `Timesheet` -> `tabTimesheet`

Example `Task` record in `tabTask`:
```text
table: tabTask

id: 8c2c2c0f-5f7a-4f45-b0dc-7f1f93931d7d
name: TSK-2026-00014
tenant_id: tenant-acme
owner: alice
created_at: 2026-06-07T08:30:00Z
modified_at: 2026-06-07T08:45:10Z
docstatus: 0
subject: "Prepare Q2 lending report"
status: "Open"
priority: "High"
due_date: 2026-06-12
project: "PRJ-OPS-001"
additional_data:
{
  "description": "Compile branch lending metrics and defaults",
  "assigned_to": "user-bob"
}
```

Key rule:
- physical fields go into real columns
- dynamic fields go into `additional_data`
- table name always comes from metadata `table_name`

**6. Audit Trail Records**
These are now ordinary documents saved into:

- `Version` -> `tabVersion`

Example `Version` row for a changed invoice:
```text
table: tabVersion

id: 3d63f90f-7391-48a8-9b8a-3e7c6d6b1d31
name: 4f7ef9cf-2f2d-4f10-a6ab-c4f44d39b0d3
tenant_id: tenant-acme
owner: alice
created_at: 2026-06-07T09:01:15Z
modified_at: 2026-06-07T09:01:15Z
docstatus: 0
ref_doctype: "SalesInvoice"
ref_name: "SINV-2026-00077"
changed_by: "alice"
additional_data:
{
  "changes": {
    "customer": { "old": "Acme Retail", "new": "Acme Holdings" },
    "remarks": { "old": "draft", "new": "approved by finance" }
  }
}
```

When it is created:
- after save
- only if `track_changes: true`
- only if there is an `oldDoc`
- only if at least one field actually changed

**7. Comments**
Comments are ordinary documents saved into:

- `Comment` -> `tabComment`

Example:
```text
table: tabComment

id: a8d5d716-d4b2-4cf8-b4db-2fa5d3e28f66
name: 13d65326-0f55-4b68-a0fc-3b9e9ef31ef0
tenant_id: tenant-acme
owner: alice
created_at: 2026-06-07T09:05:10Z
modified_at: 2026-06-07T09:05:10Z
docstatus: 0
comment_type: "Comment"
reference_doctype: "Task"
reference_name: "TSK-2026-00014"
comment_by: "alice"
additional_data:
{
  "content": "Reviewed and ready for ops signoff"
}
```

**8. File Attachments**
Files are ordinary documents saved into:

- `File` -> `tabFile`

Example:
```text
table: tabFile

id: 77572a4a-ec07-4602-b1f0-8c2e43d847f0
name: f793b8b9-5c3d-4b13-b48b-b1c12e248d46
tenant_id: tenant-acme
owner: alice
created_at: 2026-06-07T09:06:02Z
modified_at: 2026-06-07T09:06:02Z
docstatus: 0
file_name: "lending-policy.pdf"
file_url: "s3://baobab-docs/lending-policy.pdf"
is_private: true
attached_to_doctype: "Task"
attached_to_name: "TSK-2026-00014"
additional_data: {}
```

Important note:
- currently only file metadata is stored here
- the actual binary file is expected to live outside the DB, usually object storage or disk

**9. Workflow Action Logs**
These are ordinary documents saved into:

- `WorkflowAction` -> `tabWorkflowAction`

Example:
```text
table: tabWorkflowAction

id: c24f9610-6ee8-4b6b-92e5-f7d18c3279d7
name: 2c1a59de-5dc4-4d9d-8fd8-badfd09b0b7a
tenant_id: tenant-acme
owner: alice
created_at: 2026-06-07T09:06:40Z
modified_at: 2026-06-07T09:06:40Z
docstatus: 0
reference_doctype: "Task"
reference_name: "TSK-2026-00014"
current_state: "Draft"
next_state: "Approved"
action: "Approve"
completed_by: "alice"
additional_data: {}
```

**10. Child Table Records**
For metadata fields of type `TABLE`, rows are saved in the child document’s own table, not embedded.

Example:
- parent `SalesInvoice` -> `tabSalesInvoice`
- child `SalesInvoiceItem` -> `tabSalesInvoiceItem`

Child table row shape includes:
- `parent`
- `parenttype`
- `parentfield`
- `idx`

Example:
```text
table: tabSalesInvoiceItem

name: "4f0f9bca"
parent: "SINV-2026-00077"
parenttype: "SalesInvoice"
parentfield: "items"
idx: 1
item_code: "LN-FEE-001"
amount: 25.00
additional_data: {}
```

**11. Background Jobs**
From current code, the worker expects a document type:

- `BackgroundJob` -> table name depends on metadata, typically `tabBackgroundJob`

Expected stored fields include:
- `status`
- `job_class`
- `method_name`
- `arguments_json`
- `progress`
- `error_log`

Example:
```text
table: tabBackgroundJob

name: "JOB-2026-00001"
tenant_id: tenant-acme
status: "Queued"
additional_data:
{
  "job_class": "loanProvisioningJob",
  "method_name": "runMonthEnd",
  "arguments_json": "{\"as_of_date\":\"2026-06-30\"}",
  "progress": 0
}
```

Current repo note:
- the worker code exists
- this report reflects the expected persisted shape from the runtime contract
- I have not verified a `BackgroundJob` metadata file in the current repo snapshot

**12. Core RBAC / Security Documents**
Core metadata currently includes:
- `Role` -> likely `tabRole`
- `RolePermission` -> likely `tabRolePermission`

These are document-style metadata-backed records, not special hard-coded Java-only entities.

**13. What Happens At Engine Start**
Current flow, and whether it hits the DB:

1. Spring Boot starts
2. App manifests are scanned from classpath
   - DB table: none
   - stored in memory
3. Resource metadata is scanned from classpath
   - DB table: none
   - stored in memory
4. Hook beans are discovered and registered
   - DB table: none
   - stored in memory
5. `BaobabDB`, registries, services, async dispatcher come up
   - DB table: none
6. Actual document reads/writes begin hitting document tables
   - DB tables: `tabTask`, `tabProject`, `tabTimesheet`, and any other resource tables

**14. What Is Not Yet Saved In DB In Current V1**
This is important so you see the real line between current and future state.

Not DB-backed today:
- app manifests
- document metadata definitions
- form/layout definitions
- hook registrations
- in-memory registries themselves

Currently DB-backed:
- actual document records
- child table rows
- audit `Version` records
- `Comment` records
- `File` records
- `WorkflowAction` records
- any other metadata-defined resource whose table exists

**15. End-to-End Example**
A realistic save flow for `Task`:

Developer code:
```java
task.setStatus("Open");
task.setAssignedTo("user-bob");
task.addComment("Comment", "Assigned to Bob for review", "alice")
    .attachFile("brief.pdf", "s3://ops/brief.pdf", true)
    .recordWorkflowAction("Assign", "Draft", "Open", "alice");
task.save();
```

DB result:
- parent row in `tabTask`
- 1 row in `tabComment`
- 1 row in `tabFile`
- 1 row in `tabWorkflowAction`
- if `Task.track_changes = true` and this was an update, 1 row in `tabVersion`

**Summary**
The current system is split like this:

Saved in DB:
- document records in their own `tab...` tables
- operational side records in `tabComment`, `tabFile`, `tabWorkflowAction`, `tabVersion`
- child/table rows in their own child tables

Not saved in DB yet:
- app installation manifests
- metadata definitions
- layout/form definitions
- hook registration metadata