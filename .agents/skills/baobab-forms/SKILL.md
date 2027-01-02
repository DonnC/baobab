---
name: baobab-forms
description: Build and script Baobab Desk forms. Use when laying out a form, writing or debugging a client script, using frm methods, adding custom buttons, calling server methods from a form, filtering link fields, working with child tables or stepper forms, or masking and hiding fields in Desk.
---

# Baobab forms

Desk renders forms with Vant. The runtime combines the document's metadata, its stored form layout, a detached `ClientScript` and details about the current user.

**A script changes the experience, never the rules.** Hiding a field leaves it in the API response; a read-only form does not stop an HTTP write. Put mandatory rules in Java (`baobab-business-logic`) and confidential fields behind a field policy (`baobab-security`).

## Form layout

`baobab/authoring/<Document>.document.json`:

```json
{
  "name": "Project",
  "module": "task",
  "description": "Project",
  "version": "1",
  "is_child_table": false,
  "is_stepper": false,
  "is_tabbed": false,
  "show_section_navigator": false,
  "intro_color": "blue",
  "metadata": { "resource_type": "document", "tenant_scoped": true, "track_changes": true,
                "autoname": "field:project_name" },
  "sections": [{
    "id": "main", "label": "Main", "description": "", "columns_count": 2,
    "columns": [{
      "id": "left",
      "fields": [{
        "id": "project-status", "fieldname": "status", "fieldtype": "Select", "label": "Status",
        "mandatory": true, "default": "Planning", "indexed": true, "in_list_view": true,
        "options": "Planning\nDone"
      }]
    }]
  }]
}
```

Tabs: `"is_stepper": true, "is_tabbed": true`, top-level `"sections": []`, and `"steps": [{"id", "title", "sections"}]`.
Core forms keep their explanations in a last **Help** tab (a tab titled Help, or id `help`/`*-help`, is always
moved last on save and on read, and fields other apps add go into the last tab before it) (an Html field `help`, its text in `options`), and long field
explanations go there under **Fields**, not in `description`; keep `description` to a short hint.

Field properties: `id`, `fieldname`, `fieldtype`, `label`, `default`, `mandatory`, `indexed`, `in_list_view`, `unique`, `virtual`, `options`, `hidden`, `read_only`, `depends_on`, `mandatory_depends_on`, `description`, `placeholder`, `fetch_from`, `regex`, `table_fields`, `data_group`, `link_config`, `attach_config`.

- `options`: newline-separated choices for Select, the target document for Link and ChildTable.
- `regex`: field validation in the form.
- `no_copy`: the field stays out when a record is duplicated or pasted. Unique fields and passwords always do.
- `text_highlights`: `["placeholder"]` marks `{{ }}`; or `{ "pattern", "tone" }`. Data, Text and Text Editor only, and only a look.
- `fetch_from`: `link_field.field`, fills the field when the link changes. See `baobab-documents`.
- `depends_on`: visible when the expression is truthy; `mandatory_depends_on` likewise for required.

Field types: Data, Select, MultiSelect, Url, Link, Check, Int, Text, Html, Date, Float, Password, Button, Text Editor, Code, Table, JSONTable, ChildTable, Datetime, Time, Signature, Attach. Select and MultiSelect options are `value` or `value | Label` lines. Code takes a language in `options` (`json`, `html`, `javascript`, `python`, `sql`, ...). Float fields take `precision`, the decimal places kept (0 to 9, default 2; **Decimals** in the builder), for rates and measurements; changing it converts the column and keeps its values, rounded when places are removed. Give fields a `placeholder` showing an example value rather than a description; `frm.set_df_property(field, 'placeholder', ...)` changes it at runtime. Which get a column is in `baobab-documents`.

Prefer the Desk form builder, which keeps layout, metadata and code aligned. In a clone, `GET` and `PUT /api/core/document/{document}/authoring` do the same with no browser.

Apply a changed layout with `baobab document import FILE`; `--check` validates it without saving.

## Client scripts

In Desk, open a document and choose **Client Script**. Stored as a `ClientScript` document, cached for five minutes per tenant; saving through this path refreshes the cache. In a clone the script may also travel in the authoring record's `client_script`.

`GET` and `PUT /api/core/document/{document}/client-script` read and write it. That route and the generic `ClientScript` document route have separate permission paths.

Register handlers with `frm.on`. `refresh` runs when the form loads; a field name runs on that field's change.

```javascript
frm.on('refresh', (_value, frm) => {
  const canWrite = frm.metadata?.permissions?.documents?.Project?.write ?? false;
  if (!canWrite) frm.set_readonly(true);
});

frm.on('status', (value, frm) => {
  frm.set_df_property('project_name', 'read_only', value === 'Done' ? 1 : 0);
});
```

Handlers may be async, but do not depend on every dispatch awaiting them.

## The frm object

| Call | Effect |
| --- | --- |
| `frm.get_value(field)`, `frm.set_value(field, value)` | Read or set; `set_value({...})` sets several |
| `frm.has_field(field)` | Whether the form has the field |
| `frm.set_df_property(field, prop, value, childField?)` | Change `hidden`, `read_only`, `reqd`, `options` and so on. Accepts an array of fields; `childField` targets a table column |
| `frm.set_section_property(id, prop, value)` | Change a section |
| `frm.set_readonly(true)` | Make the whole form read-only |
| `frm.is_new()` | Unsaved record |
| `frm.set_intro(text, color)` | Banner above the form |
| `frm.msgprint(text, indicator)` | Message |
| `frm.confirm(text, onConfirm, onCancel)` | Confirmation |
| `frm.throw(text)` | Stop with a message |
| `frm.prompt(fields, callback, title, readOnly)` (title may be `{ title, submit_label, cancel_label }`) | Ask for values in a dialog. Desk refuses Password fields; call a server method that uses `Baobab.requireConfirmed()` instead |
| `frm.freeze(text)`, `frm.unfreeze()` | Block the form during work |
| `frm.print()` | Opens the record's Print dialog in Desk (layouts, PDF); the browser prints the page elsewhere |
| `frm.reset()` | Reset the form |
| `frm.validate()`, `frm.validate_step()` | Run validation |
| `frm.set_filter(link, filters)`, `frm.refresh_link(link)` | Narrow a link's records |
| `frm.add_row(table, row)`, `frm.remove_row(table, index)` | Change child rows |
| `frm.get_selected(table)`, `frm.set_selected(table, rows)`, `frm.remove_rows(table, rows)` | Ticked rows (editable tables tick by default; `selectable: false` off, `true` on read-only); events `<table>_select`, `<table>_remove_rows` |
| `frm.add_custom_button(label, action, type, disableOnReadonly)` | Add a button; third argument may be `{ type, group, disable_on_readonly }`. Same group = one dropdown; past 3 buttons the rest go under ⋯ at the far right (all of them on a narrow form) |
| `frm.clear_custom_buttons()` | Remove them |
| `frm.set_button_label(id, label)` | Rename a form button such as `submit` |
| `frm.set_button_property(id, prop, value)` | Change `label`, `visible`, `type`, `disable_on_readonly` |
| `frm.set_button_action(id, action)` | Change what it does; return `true` to continue |
| `frm.next_step()`, `frm.prev_step()`, `frm.go_to_step(id)`, `frm.set_step_hidden(id, hidden)` | Stepper forms (`is_stepper`), and tabbed forms (`is_stepper` with `is_tabbed`), whose tabs are steps; opening a tab fires `before_step_change` and `after_step_change` |
| `frm.go_to_tab(id)`, `frm.set_tab_hidden(id, hidden)`, `frm.current_tab()`, `frm.is_tabbed()` | Tabbed forms; `before_tab_change` / `after_tab_change` with `{ from, to }` tab ids (step events still fire) |

`frm.call({ method: '/api/...', type: 'GET', args })` calls any Baobab endpoint by path through Desk's HTTP setup and resolves `{ success, message, error }` without throwing. A bare method name posts to `/api/method/<method>`, which Baobab provides only if your app maps it; for document methods use `baobab.call_method` below.

Form behaviour belongs in a client script, never in Desk Angular code. The framework ships scripts for core documents from `baobab-server/src/main/resources/baobab/client-scripts/` (see the notification setup forms); they change only in contributor mode, through the builder and the document API alike.

## frm.metadata

Who is using the form. Handle missing values.

| Key | Contents |
| --- | --- |
| `currentUser` | `email`, `display_name`, `roles`, `primary_role` |
| `tenant.id` | Current tenant |
| `module`, `document_type`, `document_name`, `document_id` | What is open |
| `permissions.modules`, `permissions.documents` | Such as `documents.Project.write`. Desk adds them from the workspace status; `form-runtime` itself no longer carries them |
| `lifecycle.is_new`, `lifecycle.readonly` | Form state |

## The baobab helper

Global in scripts:

| Call | Effect |
| --- | --- |
| `baobab.get_doc(type, name)` | Fetch a record |
| `baobab.get_list(type, limit, offset, { filters, order_by, order })` | Fetch a page; filters are `[field, operator, value]` triples |
| `baobab.get_count(type, filters)` | Count matching records |
| `baobab.get_meta(type)`, `baobab.get_form_runtime(type)` | Schema or form runtime |
| `baobab.get_context()`, `baobab.get_current_doc()` | Request context; open document |
| `baobab.call_method(type, name, method, args)` | Call a `@BaobabMethod` |
| `baobab.msgprint(text, title)`, `baobab.notify(text, title)` | Messages |
| `baobab.confirm(text)` | Confirmation; resolves to the answer |
| `baobab.set_route(type, name)`, `baobab.new_doc(type)` | Navigate |
| `baobab.today()`, `baobab.now()`, `baobab.format_date(value, pattern)` | Dates |

## Recipes

Custom button calling the server, with a reason:

```javascript
frm.on('refresh', (_value, frm) => {
  if (frm.is_new() || frm.get_value('status') !== 'Submitted') return;
  frm.add_custom_button('Approve', async () => {
    await baobab.call_method(frm.metadata.document_type, frm.metadata.document_name, 'approve', {});
    baobab.notify('Approved');
  }, 'primary');
});
```

The server method still checks the state and the user. See `baobab-business-logic`. Reload the record after a method that changes it.

Dependent link filter:

```javascript
frm.on('brand', (value, frm) => {
  frm.set_filter('item', { brand: value });
  frm.refresh_link('item');
});
```

Show a field to one role only (presentation, not security):

```javascript
frm.on('refresh', (_value, frm) => {
  const roles = frm.metadata?.currentUser?.roles ?? [];
  frm.set_df_property('internal_notes', 'hidden', roles.includes('Finance') ? 0 : 1);
});
```

Table column:

```javascript
frm.set_df_property('sub_task_items', 'read_only', 1, 'status');
```

## Field masking

Choose by threat. For display tidiness, use a script. For a value the user must not have, use `BaobabFieldPolicy`: the value never leaves the server.

## Production changes

In production Desk runs a script's `approved_script`, not `script`. The shipped **Client Script Approval** workflow
(`revisable`) sends each change to System Manager; the writer can't approve; approval copies `script` into
`approved_script`, which no one else can write; **Revise** opens the next change while the approved code keeps running.
App-shipped scripts run as shipped; scripts with no `approved_script` yet (older ones) run as saved; builder mode runs
them as saved; disabling the workflow runs them as saved. The shipped rules **Client script changed** and **Client
script deleted** tell System Managers in the bell. The script editor in Desk lists these calls with snippets.

## Portals

The form renderer and these scripts are Desk features. Importing `@baobab/web` does not run them in a portal. See `baobab-portals`.

## Custom workspaces and the default document view

Operational/core workspaces must expose a Default document view link. Shared routes are
`/desk/documents/:documentType` for the schema list and `/desk/documents/:documentType/:name` for the form.
Route data uses `DEFAULT_DOCUMENT_VIEW_DATA_KEY` from routes.const.ts. Default-view row/new/designer links
stay in that route; `?mode=dev` retains the usual authoring path. Workspace view returns to the custom screen.
The default route bypasses bespoke Client Script/Web Page/Version presentations, but preserves client scripts,
permissions, readonly state and server authoring checks. Core authoring still needs the normal explicit
configuration and design permission; opening the default view grants nothing.

Server-managed `document_schema.read_only` also applies to the default view: no save/copy/delete or mutable
record actions. Inspect fields without turning them into a Desk editor. Core schema authoring is separate
and still governed by its explicit configuration/permissions.

## Polymorphic inspection references

Use native Vant Link fields for record references, including read-only core forms. Baobab's record-load
adapter resolves `options: "field:reference_type"` from that sibling's stored value into a normal Link target
and data source. This is an inspection-time Baobab hint, not a Vant schema property or live dependent-picker
contract. Missing target types remain plain data. Keep polymorphic storage fields/IDs unchanged, without
adding a fixed foreign key. Audit's reference_id opens the stable target; reference_name preserves the name
at occurrence. Identity strings (anonymous/system/external/machine actors) are not automatically User links.
List authoring flags fall back to metadata when omitted; explicit false still hides a default column.

Polymorphic `field:` Links must compile to DATA storage in BaobabExtractedSchemaMapper, never fixed UUID Link storage. Fresh-schema tests must cover draft/string references as well as persisted UUIDs; an already-running schema can hide an incorrect mapping. Shared Java prefix: BaobabConstants.Metadata.DYNAMIC_LINK_PREFIX.

## Native form commands in Desk

Prefer Vant's existing formReady/VfFormContext.add_custom_button API for form commands.
VantWrapper forwards formReady; register runtime callbacks after renderer initialization rather than
putting functions into a JSON schema that the wrapper clones. Return false from a command callback to
suppress the ordinary formAction/save event. Preserve unrelated app-added buttons when refreshing defaults.
User credential actions use this path and the same controller as the User workspace. They save immediately
after confirmation; pending profile edits must be saved first. Other profile fields use the normal Save.
