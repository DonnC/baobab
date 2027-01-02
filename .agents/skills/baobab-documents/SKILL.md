---
name: baobab-documents
description: Define and change Baobab documents. Use when adding a document or field, editing a bresource or document.json file, choosing physical or JSON storage, configuring naming, adding links or child tables, understanding generated _X.java classes, or writing Liquibase migrations.
---

# Baobab documents

A document is a business record type defined by metadata. Baobab generates its Java classes and migrations and serves a REST API for it.

## The files

| File | Owner | Purpose |
| --- | --- | --- |
| `resources/baobab/metadata/<Document>.bresource.json` | Generated, reviewed | Identity, fields, storage, naming, relations |
| `resources/baobab/authoring/<Document>.document.json` | Generated, reviewed | Form layout |
| `document/_<Document>.java` | **Generated. Never edit** | Field accessors, rewritten on every save |
| `document/<Document>.java` | You | Created once, never overwritten |
| `service/<Document>Service.java` | You | Created once, never overwritten |
| `db/changelog/updates/<timestamp>_sync_<document>.xml` | Generated, reviewed | Liquibase migration |

## How to change a document

The safest path keeps every file aligned: save through the form builder or the authoring API, on a clone (runtime mode `builder`).

**Desk:** open the document, or create one, and use the form builder. Saving validates, writes the metadata and authoring files, regenerates Java, generates and runs a changelog, and registers the document.

**API, with no browser:** read, change, write back the same shape. The caller needs `design` on the document.

```bash
BASE=http://127.0.0.1:8080
AUTH="-u developer-client:developer-secret -H X-Baobab-Tenant:default"
curl $AUTH $BASE/api/core/document/Expense/authoring > expense.json
# Edit vant_schema (layout) and extracted_schema (the contract) together
curl $AUTH -X PUT -H "Content-Type: application/json" -d @expense.json \
  $BASE/api/core/document/Expense/authoring
```

The body has `vant_schema`, `extracted_schema` and `client_script`. `extracted_schema` needs `document_type`, `module` (the app id) and `fields`; see the contract below.

A save is live at once: the running backend has the new fields and table, so `baobab up --watch` does not restart for it. The regenerated `_<Document>.java` is compiled with your next Java change (or `baobab up`); until then the new fields are reached by name, not by getter. Inspect the diff.

**Editing files by hand** is possible but easy to get wrong. Change metadata, authoring and `_<Document>.java` together and add a changelog. At startup the server applies metadata to the database by itself, so a forgotten changelog may seem fine locally. Prefer the API.

Requirements and warnings:

- The module must resolve to an app manifest. Otherwise files and source are skipped with only a log warning, so confirm the files changed.
- Files, schema and registry are updated in separate steps, not one transaction. After a failed save, inspect them rather than assuming a retry rolls back.
- Core documents are locked unless `baobab.runtime.allow-core-document-authoring=true`, which is only for framework contributors.
- Runtimes run in `live` mode, which refuses authoring. Changes reach production as an app release.

## Metadata

```json
{
  "resource_name": "Expense",
  "module": "expenses",
  "tenant_scoped": true,
  "autoname": "EXP-{YYYY}-{#####}",
  "track_changes": true,
  "fields": [
    {
      "field_id": "expense-title",
      "fieldname": "title",
      "label": "Title",
      "fieldtype": "data",
      "storage": "physical",
      "required": true,
      "indexed": true,
      "in_list_view": true
    }
  ]
}
```

- `tenant_scoped`: keep `true` unless a document is deliberately shared by all tenants.
- `track_changes`: writes `Version` history on update. Off by default, so do not assume history exists.
- `track_views`: records who opens a record (`document.viewed`). Off by default; `baobab.audit.track-views` lists types an app does not own.
- `user_cannot_create`: for documents only code creates.
- `single`: one record per workspace, named after the document type (settings, for example). Reading
  `GET /api/document/<Type>/<Type>` returns the saved record or an unsaved one with defaults; `PUT` to the same path
  creates it the first time. A second create is refused (409), and delete and rename are refused. In Java,
  `Baobab.single(MySettings.class)` (or `Baobab.single("MySettings")`) returns it, trusting the caller like
  `Baobab.service`; save it with `Baobab.service(MySettings.class).save(record)`. Desk opens the form directly,
  without a list. A child table cannot be single, and cannot have a table of its own yet (refused on save). Turning `single` on keeps an existing record (renamed after the
  type) and is refused while a workspace holds several. Branding and AI Settings are single.
- `tree`: records sit under records of the same type. `{"parent_field": "parent_unit"}` (a Link to the same type) is
  required; optional `group_field` (Check: only groups get children), `order_field` (number), `code_field`,
  `badge_field`, `value_fields` (up to 3, shown on the right in Desk) and `max_depth` (1–32). Baobab keeps hidden
  `tree_path`/`tree_depth` columns, refuses loops, non-group parents, too many levels and deleting a record with
  children, and moves a branch when the parent field is saved. Filter with `descendant of`; Java `Baobab.tree(type)`.
  Not for child tables or single types. Level names, unit types and totals belong to apps. See `docs/build/trees.mdx`.
- `submittable: true` makes records final once submitted: Draft (docstatus 0), Submitted (1), Cancelled (2).
  Submitted and cancelled records don't change; a wrong one is cancelled and amended into an editable draft copy.
  Adds system fields `amended_from` and `cancel_reason`. Steps: `Baobab.documents(type).submit(name) / cancel(name, reason) / amend(name)` (copy named
  `NAME-1`), `submitAll(filters) / cancelAll(filters, reason)` as background batches; REST
  `POST /api/document/{type}/{name}/submit|cancel|amend` and `/{type}/submit-all|cancel-all`. Rights are role
  actions `submit`, `cancel`, `amend`. Hooks `BEFORE_SUBMIT, ON_SUBMIT, BEFORE_CANCEL, ON_CANCEL, ON_AMEND` run in the
  step's transaction. Saves never change docstatus; submitted records refuse changes and deletes; links
  refuse cancelled targets; cancel is refused while submitted records link to it. Turning it off is refused while
  submitted records exist. Not for child tables, single types or master data. See `docs/build/final-documents.mdx`.
- A document type is named from its label: "Supplier payment" becomes `SupplierPayment` (`BResourceDefinition.nameFor`), in Desk, REST authoring and Java alike. The name never changes: a design naming another type, a definition file whose name differs from its `resource_name`, and an app update missing an installed type are all refused. The label may change.
- Baobab names the table `tab` plus the document name; leave `table_name` out: no definition may choose another, from a file, the builder or Java. `resource_label` defaults to the name in words; add it only to differ. Files keep only what was chosen: switches that are off and empty values are left out, and Desk's form builder writes them that way (`BResourceFiles`).
- `indexed`: adds a database index to a physical column (runtime schema sync; never written into app changelogs).
- `indexes` (on the document type): `[{"fields": ["unit", "to_date", "from_date"]}]`, an index over 2–4 physical fields in that order (after `tenant_id`), at most 5 per type, named `cidx_<document>_<columns>`, built and dropped concurrently on PostgreSQL. Use it when lists filter on one field and narrow by others, so reads follow matching rows, not table history (`BIndexDefinition`, `definition.withIndexes(...)`). In authoring JSON: `metadata.indexes`.
- `unique`: saves refuse a second record of the tenant with the same non-empty value (`BaobabValidationException` naming the field); blank values are stored as NULL. Physical fields also get a `(tenant_id, column)` unique index named `fuq_<document>_<column>`; existing duplicates hold the index back (logged) until they are fixed. Checked after `beforeSave`, so hooks that set the value are covered. Child-table rows saved with their parent rely on the index only.
- Design saves write a `db/changelog/updates/*_sync_*.xml` only when the live table really differs; startup schema sync builds every table from its definition.

Every table also has system columns, set by the server and ignored from request bodies: `id`, `name`, `tenant_id`, `owner`, `created_by`, `created_at`, `modified_by`, `modified_at`, `version`, and the JSON column `additional_data`.

## Field types and storage

The form builder uses authoring types; metadata stores the mapped type.

| Authoring type | Metadata `fieldtype` | Stored in |
| --- | --- | --- |
| Data, Url | `data` | Own column |
| Password | `secret` | Own column, encrypted; see `baobab-security` (Secret fields) |
| Select | `select` | Own column |
| Int | `int` | Own column |
| Float | `float` | Own column, `decimal(16+p, p)` with `precision` p decimal places (0 to 9, default 2) |
| Currency | `currency` | Own column like Float (`BigDecimal`); `options` is a code (`USD`) or the field holding the code; forms, lists and prints show the code |
| Percent | `percent` | Own column like Float (`BigDecimal`); shown with `%` |
| Duration | `duration` | Own column, `bigint` whole seconds (`Long`); typed and shown as `1d 2h 30m`; `BaobabDurations.parse/format` in Java |
| Date | `date` | Own column |
| Datetime, Time | `datetime` | Own column |
| Check | `boolean` | Own column |
| Link | `link` | Own column |
| Text, Text Editor, Code, JSONTable | `text` | `additional_data` |
| MultiSelect | `multiselect` | `additional_data`, a JSON list; typed classes get `List<String>` |
| Html | `text` | `additional_data` |
| Attach, Signature | `data` | `additional_data`; the file is a `File` record |
| ChildTable | `table` | Rows of the child's table |
| Button | none | Form only |

Data, Select and plain Link columns are `varchar(255)`; saves refuse longer values with the field's name. Select/MultiSelect options are `value` or `value | Label` lines (`BaobabFieldValues.optionValues` reads them); MultiSelect values go through `BaobabFieldValues.stringList`, which accepts lists, JSON lists and comma text. Prefer Code (with a language in `options`) over Text for JSON, HTML, scripts and stack traces, and MultiSelect over comma-separated Data.

`storage` is `physical` or `jsonb`. Marking a field `virtual` in authoring forces `additional_data`. `BFieldType.isNumber()` and `keepsDecimals()` say which types hold numbers. Definition and form files are written by `BaobabJsonUtils.toFileJson` (`"key": value`, two spaces, `\n`), and generated classes import only what they use, so a save changes only what changed. The form type `Table` is treated as `JSONTable`.

**Only fields with their own column can be filtered, indexed or constrained.** Choose storage for how the field is queried. Set `indexed` for fields you filter or join on.

In a typed class, `additional_data` fields are accessed through generated methods using `readDataValue` and `putDataValue`. A plain Java field added by hand is not saved.

## Naming

`autoname` sets the record's `name`, the key used in URLs:

| Value | Name |
| --- | --- |
| Empty or `UUID` | The record's id |
| `field:project_name` | That field's value; blank is refused |
| `autoincrement` | A five-digit sequence |
| `TSK-{YYYY}-{#####}` | A pattern |

Pattern tokens: `{YYYY}`, `{YY}`, `{MM}`, `{DD}`, `{#####}` (the number of `#` sets the digits), and `{fieldname}` for a field's value. A pattern needs a sequence token. Sequences are per tenant, per document and per resolved prefix.

`name` is not always the UUID: `field:` names can change. Links store ids for that reason.

## Relations

| `fieldtype` | Relation | Example |
| --- | --- | --- |
| `link` | Points to one other document | `Task` to `Project` |
| `table` | Owns many child rows | `Task` to `SubTaskItem` rows |

`options` names the target or child document:

```json
{ "fieldname": "project", "fieldtype": "link", "options": "Project", "storage": "physical", "indexed": true },
{ "fieldname": "sub_task_items", "fieldtype": "table", "options": "SubTaskItem", "storage": "jsonb" }
```

`link_filters` limits which records a Link can choose (`{"is_group": 0}`, up to 5 field = value conditions; `link_config.filters` in the form, checked on every save; the builder offers Groups only / Only records that are not groups for tree types).

`fetch_from` fills a field from a link in the same record or row, in the form and on save: `"fetch_from": "task.project"`. A value given explicitly is kept, and only what the user may read is copied. Use it instead of a client script or hook. Put it in both `vant_schema` and `extracted_schema`.

Generated Java:

```java
private UUID project;                 // A link stores the target's id, not its name
private Project projectDoc;           // Hydrated only when requested
private UUID assignedTo;              // Link to a document the app does not own
private GenericDocument assignedToDoc;
private List<SubTaskItem> subTaskItems = new ArrayList<>();
```

Change child rows through the list and save the parent; do not write child SQL. Deleting a record deletes its child rows. A child document is marked `is_child_table` in authoring.

Reads return link ids and hydrate child rows. Fetch a link's document only where needed, and avoid walking a graph per list row. See `baobab-data-access`.

Desk renders links as searchable pickers and tables as editable grids.

## Typed class

```java
package com.baobab.task.document;

public class Task extends _Task {
    // Helpers that belong to the record. Rules go in the service.
}
```

`BaobabDocument` gives `getData()`, `fieldValue(fieldname)` and typed `fieldValue(fieldname, Type.class)` (real column first, then extra data; converted like request JSON), `addComment`, `attachFile`, `recordWorkflowAction`, and the convenience `save()`, `insert()` and `deleteDoc()`.

## Migrations

`BaobabGeneratorService` compares metadata with the database and writes a timestamped Liquibase file. Review generated migrations like code.

Startup order: authoring state (120), app changelogs (180), schema sync (200: tables first, then relations), job storage (210), app state (220), security (225), Web Pages (260). Apps run in `install_order`, files sorted within an app. Unchanged changelogs and schemas are skipped through `baobab_applied_changelog`.

Rules:

- **Never edit, rename or delete a migration that has run.** Add a new file; Liquibase refuses a changed one at start.
- **Released migrations must be additive.** New files must be Liquibase XML and may only use: `createTable`, `addColumn`, `createIndex`, `addUniqueConstraint`, `addForeignKeyConstraint`, `addCheckConstraint`, `addPrimaryKey`, `createSequence`, `insert`, and existence preconditions (`tableExists`, `columnExists`, `indexExists`, `foreignKeyConstraintExists`, `primaryKeyExists`, `sequenceExists`, with `not`, `and`, `or`).
- Avoid raw `<sql>`, custom changes, drops, renames and type changes in migrations a server will run; back up before a server takes them.
- A field disappearing from a form is not a reason to drop its column. Leave columns in place.
- To change a value or a type, add a new field and move data with a job through the document service.
- Definitions own document tables, columns, link foreign keys and the `fidx_`/`fuq_` indexes. Migrations own other indexes, constraints and tables that are not documents. A column no field describes is set aside as `__del_…`.
- Defaults fill new records only. `required` is checked on every save, after hooks, also in table rows; a record whose field was already empty still saves. Fields that are hidden or conditional in the form, or that its script hides or makes optional, are checked by the form only; use a hook for those.
- To rename, retype or split a field on a live system: add the new one, fill it with a job, switch code over, then keep the old one hidden and read-only.
- A field made unique while records share a value gets its index only once they are fixed; `kind` `UNIQUE_WAITING` below.
- Check with `baobab document check [TYPE]`, `GET /api/system/schema?document=TYPE` (design rights) or `Baobab.schema().differences("Task")` (checks no permissions). Guide: docs/build/schema-changes.mdx.

```xml
<changeSet id="20261105120000-expense-add-currency" author="your-name">
    <preConditions onFail="MARK_RAN">
        <not><columnExists tableName="tabExpense" columnName="currency"/></not>
    </preConditions>
    <addColumn tableName="tabExpense">
        <column name="currency" type="varchar(140)"/>
    </addColumn>
</changeSet>
```

## Core documents

The framework's own documents, which apps can link to: `User`, `UserRoleAssignment`, `Role`, `RolePermission`, `Comment`, `Version`, `File`, `WorkflowAction`, `ClientScript`, `WebPage`, `ExceptionLog`, `BackgroundJob`, `ScheduledJob`, `InstalledApp`, `InstalledAppEvent`.

Core system DATETIME source generation uses java.time.Instant, matching UTC evidence timestamps. App
DATETIME generation retains its existing LocalDateTime contract. Generate base classes through the existing
generator/template; never manually patch generated accessors. A contributor creates or changes a core document by saving it
(form builder or `baobab document import`) with `baobab.runtime.allow-core-document-authoring=true`
(`BAOBAB_RUNTIME_ALLOWCOREDOCUMENTAUTHORING=true baobab up`): that writes its JSON, `document/_X.java` and, when missing,
`document/X.java` in baobab-core. Core documents get no service class or changelog; tables come from definitions at start.

Core inspection forms use real section columns in authoring JSON; columns_count alone does not distribute a single fields array. Group summary/identity/reference/diagnostics into intentional sections. Server-managed forms remain read-only with hidden save actions; do not change the physical schema for layout. Document Activity shows 20 Version rows only, with filtered continuation; global Activity owns audit actions.

## Adding fields to a document another app owns

To add fields to `User`, another core document or another app's document, customize it instead of editing it. See `docs/build/customization.mdx`.

- In builder mode, open the document's list in Desk and use **Customize form** (the wrench), or `PUT /api/core/document/{document}/customizations/{app_id}`. Only apps installed from source can keep customizations.
- Each field is one file in the app: `src/main/resources/baobab/customizations/<Document>/custom_<app_id>_<field>.json`, holding `document_type`, `placement` (`after`, `before` or `column`) and `field`. Sections use `custom_<app_id>_section_<name>.section.json`.
- Names are `custom_<app_id>_<field>`, with any `-` in the app id written as `_` (`fvd-stock` gives `custom_fvd_stock_`), and cannot change once saved. The customizations API returns each app's `field_prefix`. Original fields stay locked: no moving, relabelling or hiding them (use a Client Script for behaviour).
- Custom fields are real columns, apply in app install order, and are read and written by the generic and typed document APIs. Records Baobab writes itself (Background Job, Exception Log, Version, Audit Event and similar) cannot be customized.
- A document's own fields may not start with `custom_`.
- Removing a custom field retires its column (data kept). Uninstalling the app (`baobab app uninstall`) drops its custom columns, including retired ones, and removes its keys from records' JSON data.

## Printing

See `docs/build/printing.mdx`. Every saved record prints from its form with no setup: Desk's **Print** button shows
the page, a layout picker, Print and Download PDF. Hidden, password, button and `print_hide` fields are left out, and
the saved record prints, as the person may read it. A form in steps prints every step under its title; hidden and
`print_hide` sections are left out; tables print their listed columns (only `in_list_view` ones past 12), with a
total row for amount-like number columns or ones with `print_total`. A **Letterhead** document
(`header`, `footer` as cleaned HTML; `{{ branding.logo }}`, `{{ branding.name }}`, `{{ branding.color }}`; one
`is_default`) prints its header on the first page and its footer on every page; a Print Layout's `letterhead` link picks another, and its own header or footer
replaces it. Baobab ships two (`letterhead_key` baobab-simple, the default, and baobab-company), updated like shipped
print layouts. Design text and headings use `{{ field }}` and `{{ document.title }}`. Fields of linked records print by
path: `${linked.customer.tin}` in templates, `{{ customer.tin }}` in designs (only named paths are read, with the
printing user's access; up to 3 Links). A record not reached by a Link: `record("Task", raw.task_ref).status` in templates
and HTML blocks (exact name or id, read as the printing user, at most 20 per printout, passwords and tables left out).
Amounts in words: `${amountInWords(raw.total, "USD")}` or `amountInWords(raw.total, "rand", "cents")`; in Java
`com.baobab.core.utils.BaobabAmountWords`. Papers `Receipt 80mm` and `Receipt 58mm` print one roll page as long as the
receipt. Table rows in templates are `tables.<field>.rows`. A Float with `precision` prints all its decimals. `Baobab.print().previewLetterhead(header, footer)` /
`POST /api/print/letterhead-preview` show one on a sample page.
- A Print Layout's `design` (JSON) holds blocks in `header`, `body` and `footer` zones: `field`, `fields`, `table`,
  `text` and `heading` (with `{field}` placeholders), `image`, `approvals` (workflow decisions), `signoff` (signature
  lines), `html` (a FreeMarker template like a Body, checked the same way; the builder opens a template-only layout as
  one html block), `divider`, `spacer`, `page_break`; each with `width` (full, three_quarters, two_thirds, half, third,
  quarter), `align`, `label`, `hide_empty`, `boxed` and a server-checked
  `print_if` {field, op, value}. A zone with blocks replaces its template. Passwords and unknown fields are refused
  on save. `Baobab.print().designFromForm(type)` / `GET /api/print/{type}/design-from-form` gives a starter design. In Desk,
  the Print Layout form's **Open builder** (`/desk/build/print-builder/<layout>`) edits the design in vant-flow's page
  builder with print blocks only, beside a live server preview of a chosen record.

- **Print Layout** records (Build › Print layouts) change one document type's printout: paper (A4, A5, Letter,
  Legal), orientation, margin 5–40 mm, header (first page), body, footer (every page, with Page X of Y), styles, and
  one default per type. Parts are sandboxed FreeMarker HTML with `doc` (formatted), `raw`, `document`, `tables`,
  `sections`, `branding`, `printed`; write `${doc.field!}` for values that may be empty. Templates that call Java
  (`?new`, `?api`) are refused on save.
- Apps ship layouts as `src/main/resources/baobab/print-layouts/*.printlayout.json` with a stable `layout_key`;
  edited copies are kept on update, and enabled/default are never changed by an update.
- Java: `Baobab.print().layouts(type)`, `.html(type, name, layoutTitle)`, `.pdf(type, name, layoutTitle)` and
  `.pdf(..., OutputStream)`, checked as the current user. REST: `GET /api/print/{type}/layouts`,
  `GET /api/print/{type}/{name}?layout=&format=html|pdf&download=` (`layout=form` forces the form's own; Java `BaobabPrinting.FORM`), `POST /api/print/preview` (Java `Baobab.print().preview(type, name, new BaobabPrinting.Draft(...))`). Templates format with FreeMarker built-ins on `raw.<field>` (`?date.iso?string("dd MMM yyyy")`, `?string["#,##0.00"]`); Text Editor values print with `?no_esc`; `tables.<field>.available` lists up to 24 columns.
- Sending: Print dialog **Send**, `Baobab.print().send(type, name, new BaobabPrinting.Sending(to, subject, message,
  layout))`, `POST /api/print/{type}/{name}/send`. Up to 20 of email, `role:Name` or outside address; each person
  gets a PDF made at send time as they may read the record; outside addresses need share permission. Event
  `baobab.printout`. Notifications attach printouts with `NotificationBuilder.attachPrintout([layout])` (add `.printoutAsWorkspace()` in server code for one complete PDF to every recipient, outside addresses included; rules: **Printed as** = The workspace, needing Notification Rule's `send_full_printouts` right) or a
  Notification Rule's **Attach the printout**; channels opt in with `BaobabNotificationChannel.attachments()` and
  read `ChannelMessage.attachments()` (`ChannelAttachment`, 10 MB cap); outside addresses get the file only when the
  sender may share.
- PDFs for anything else: `Baobab.pdf().render(html)` or `render(html, new BaobabPdfOptions(accessible, maxPages),
  out)` (`.withRoll(80)` on the options for a receipt roll). QR codes and barcodes: `<img data-barcode="qr" data-value="..." data-size="25">` in any layout or letterhead, the `barcode` design block, `Baobab.qr(text)` / `Baobab.barcode(format, text)` (`.size()`, `.color()`, `.png()`, `.svg()`, `.dataUri()`) and `GET /api/barcode?text=`. For engine features not wrapped (SVG, bookmarks, PDF/A), depend on `extensions/baobab-pdf` and
  start from `BaobabPdf.builder()`, which already blocks network and file access and sets limits. Without the
  module, `Baobab.pdf()` throws `BaobabPrintException` (NOT_INSTALLED).
- Fonts beyond Latin: `.ttf` files in the folder `baobab.pdf.fonts` (`BAOBAB_PDF_FONTS`); file name = font-family.
- Limits: 1,000 child rows, 2,000 pages, images 2 MB each and 12 MB a page (no SVG), three PDFs at once per server
  (a fourth waits 20 s, then "busy"), 50 layouts per type, 200,000 characters per part.
- `frm.print()` in a form script opens the same Print dialog in Desk (vant-flow `VF_PRINT_HANDLER`).
