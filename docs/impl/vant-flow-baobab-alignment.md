# Vant Flow and Baobab Schema Alignment

This note defines the contract Baobab should use when a document is authored in Vant Flow.

The goal is simple:

- Vant remains the source for form authoring and layout
- Baobab derives a stable backend contract from that Vant document
- the backend generates metadata, models, services, and migrations from the derived contract

At the moment, the repository is only partially aligned. This document makes the intended shape explicit.

## 1. The Main Rule

Baobab must treat a document definition as having two different but related forms:

1. the full Vant authoring schema
2. the flattened Baobab generation contract

The first one exists for Desk, rendering, and later editing.
The second one exists for backend generation and runtime metadata.

Baobab should persist the authored source, and it may derive the backend bridge when needed.

## 2. What Baobab Must Persist

For every authored document, Baobab should persist:

1. `vant_schema`
   - the exact `DocumentDefinition` used by Vant Flow
   - includes sections, columns, descriptions, layout intent, actions, and UI metadata

2. `bresource_definition`
   - the interpreted Baobab metadata used by runtime and generation
   - this is the object shape Baobab already serves today from `.bresource.json`

3. optional derived cache:
   - `baobab_contract`
   - only if Baobab wants a cached extraction for performance, indexing, diffing, or audit snapshots
   - this is not the primary source and does not need to be stored if it can be deterministically replayed from `vant_schema`

In other words:

- `vant_schema` is the authored source
- `baobab_contract` is the stable bridge, but it can be derived on demand
- `bresource_definition` is the runtime metadata

### Recommended persistence rule

The safest default is:

- always store the full Vant schema
- always store or regenerate the definitive `BResourceDefinition`
- do not store the extracted contract unless there is a concrete need

That means Baobab does not need to persist `extractedSchema` as a primary record.
It only needs a deterministic extractor that can replay the important backend shape from the saved full Vant schema whenever:

- a DocType is newly saved
- a DocType is edited
- generation needs to re-run
- metadata needs to be rebuilt
- migration diffing needs to happen

## 3. Canonical Vant Authoring Example

Below is a detailed example of the kind of Vant document Baobab should accept as the authoring source.

It intentionally covers:

- standard physical fields
- dynamic JSONB fields
- `Url` as the Vant lookup field
- `Link` as the Baobab document relationship field
- `JSONTable` as inline JSON rows
- `ChildTable` as a true child-document relation
- media fields
- child doctype support
- list-view flags
- backend-related flags like index, unique, and virtual

```ts
import type { DocumentDefinition } from 'vant-flow';

export const workOrderSchema: DocumentDefinition = {
  name: 'WorkOrder',
  module: 'field_service',
  description: 'Service operation document authored in Desk using Vant Flow.',
  version: '1',
  is_child_doctype: false,
  is_stepper: false,
  show_section_navigator: true,
  intro_text: 'Use this document to coordinate service execution and record outcomes.',
  intro_color: 'blue',
  metadata: {
    resource_type: 'document',
    app: 'baobab-field-service',
    autoname: 'WO-{YYYY}-{#####}',
    tenant_scoped: true,
    track_changes: true
  },
  sections: [
    {
      id: 'section_identity',
      label: 'Identity',
      description: 'Core business identity and routing fields',
      columns_count: 2,
      columns: [
        {
          id: 'identity_left',
          fields: [
            {
              id: 'work-order-subject',
              fieldname: 'subject',
              fieldtype: 'Data',
              label: 'Subject',
              mandatory: true,
              indexed: true,
              in_list_view: true,
              unique: false,
              virtual: false,
              description: 'Short human-readable summary'
            },
            {
              id: 'work-order-status',
              fieldname: 'status',
              fieldtype: 'Select',
              label: 'Status',
              mandatory: true,
              default: 'Draft',
              indexed: true,
              in_list_view: true,
              options: 'Draft\nOpen\nIn Progress\nCompleted\nCancelled'
            },
            {
              id: 'work-order-priority',
              fieldname: 'priority',
              fieldtype: 'Select',
              label: 'Priority',
              mandatory: true,
              default: 'Medium',
              indexed: true,
              in_list_view: true,
              options: 'Low\nMedium\nHigh\nUrgent'
            },
            {
              id: 'work-order-customer-name',
              fieldname: 'customer_name',
              fieldtype: 'Data',
              label: 'Customer Name',
              mandatory: true,
              indexed: true,
              in_list_view: true
            },
            {
              id: 'work-order-site-location',
              fieldname: 'site_location',
              fieldtype: 'Data',
              label: 'Site Location',
              mandatory: false,
              indexed: false,
              in_list_view: false
            }
          ]
        },
        {
          id: 'identity_right',
          fields: [
            {
              id: 'work-order-scheduled-date',
              fieldname: 'scheduled_date',
              fieldtype: 'Date',
              label: 'Scheduled Date',
              mandatory: false,
              indexed: true,
              in_list_view: true
            },
            {
              id: 'work-order-visit-time',
              fieldname: 'visit_time',
              fieldtype: 'Time',
              label: 'Visit Time',
              mandatory: false,
              indexed: false,
              in_list_view: false
            },
            {
              id: 'work-order-dispatched-at',
              fieldname: 'dispatched_at',
              fieldtype: 'Datetime',
              label: 'Dispatched At',
              mandatory: false,
              indexed: true,
              in_list_view: true
            },
            {
              id: 'work-order-estimated-hours',
              fieldname: 'estimated_hours',
              fieldtype: 'Float',
              label: 'Estimated Hours',
              mandatory: false,
              default: 2.5,
              indexed: false,
              in_list_view: false
            },
            {
              id: 'work-order-team-size',
              fieldname: 'team_size',
              fieldtype: 'Int',
              label: 'Team Size',
              mandatory: false,
              default: 1,
              indexed: false,
              in_list_view: false
            }
          ]
        }
      ]
    },
    {
      id: 'section-relations',
      label: 'Relations',
      description: 'Baobab relationship fields and lookup helpers',
      columns_count: 2,
      columns: [
        {
          id: 'relations_left',
          fields: [
            {
              id: 'work-order-technician',
              fieldname: 'assigned_technician',
              fieldtype: 'Link',
              label: 'Assigned Technician',
              options: 'Technician',
              mandatory: true,
              indexed: true,
              in_list_view: true,
              virtual: false,
              description: 'True Baobab 1-1 or N-1 relationship'
            },
            {
              id: 'work-order-customer-asset',
              fieldname: 'customer_asset',
              fieldtype: 'Link',
              label: 'Customer Asset',
              options: 'CustomerAsset',
              mandatory: false,
              indexed: true,
              in_list_view: true,
              virtual: false
            },
            {
              id: 'work-order-service-template',
              fieldname: 'service_template_lookup',
              fieldtype: 'Url',
              label: 'Service Template Lookup',
              mandatory: false,
              virtual: true,
              placeholder: 'Lookup remote templates',
              description: 'This is the Vant lookup field, not a Baobab relationship field'
            }
          ]
        },
        {
          id: 'relations_right',
          fields: [
            {
              id: 'work-order-external-reference',
              fieldname: 'external_reference',
              fieldtype: 'Data',
              label: 'External Reference',
              mandatory: false,
              indexed: true,
              unique: true,
              in_list_view: false,
              virtual: false
            },
            {
              id: 'work-order-customer-portal-password',
              fieldname: 'customer_portal_password',
              fieldtype: 'Password',
              label: 'Customer Portal Password',
              mandatory: false,
              virtual: true,
              read_only: false
            },
            {
              id: 'work-order-billable',
              fieldname: 'billable',
              fieldtype: 'Check',
              label: 'Billable',
              default: true,
              mandatory: false,
              indexed: false,
              in_list_view: false,
              virtual: false
            }
          ]
        }
      ]
    },
    {
      id: 'section-notes',
      label: 'Notes and Evidence',
      description: 'Flexible and document-heavy fields',
      columns_count: 2,
      columns: [
        {
          id: 'notes_left',
          fields: [
            {
              id: 'work-order-fault-description',
              fieldname: 'fault_description',
              fieldtype: 'Text',
              label: 'Fault Description',
              mandatory: true,
              virtual: true,
              description: 'Long text stored in JSONB'
            },
            {
              id: 'work-order-completion-notes',
              fieldname: 'completion_notes',
              fieldtype: 'Text Editor',
              label: 'Completion Notes',
              mandatory: false,
              virtual: true
            }
          ]
        },
        {
          id: 'notes_right',
          fields: [
            {
              id: 'work-order-attachments',
              fieldname: 'attachments',
              fieldtype: 'Attach',
              label: 'Attachments',
              mandatory: false,
              virtual: true
            },
            {
              id: 'work-order-customer-signature',
              fieldname: 'customer_signature',
              fieldtype: 'Signature',
              label: 'Customer Signature',
              mandatory: false,
              virtual: true
            }
          ]
        }
      ]
    },
    {
      id: 'section-table-fields',
      label: 'Rows',
      description: 'Both inline JSON rows and relational child rows',
      columns_count: 1,
      columns: [
        {
          id: 'rows_only',
          fields: [
            {
              id: 'work-order-checklist-json',
              fieldname: 'checklist_json',
              fieldtype: 'JSONTable',
              label: 'Checklist JSON',
              mandatory: false,
              virtual: true,
              table_fields: [
                {
                  id: 'checklist-item-title',
                  fieldname: 'title',
                  label: 'Title',
                  fieldtype: 'Data',
                  mandatory: true
                },
                {
                  id: 'checklist-item-done',
                  fieldname: 'done',
                  label: 'Done',
                  fieldtype: 'Check',
                  mandatory: false,
                  default: false
                },
                {
                  id: 'checklist-item-notes',
                  fieldname: 'notes',
                  label: 'Notes',
                  fieldtype: 'Text',
                  mandatory: false
                }
              ]
            },
            {
              id: 'work-order-line-items',
              fieldname: 'line_items',
              fieldtype: 'ChildTable',
              label: 'Line Items',
              options: 'WorkOrderLineItem',
              mandatory: false,
              virtual: false,
              description: 'True relational child document table'
            },
            {
              id: 'work-order-refresh-pricing',
              fieldname: 'refresh_pricing',
              fieldtype: 'Button',
              label: 'Refresh Pricing',
              hidden: false
            }
          ]
        }
      ]
    }
  ],
  actions: {
    submit: {
      label: 'Save',
      visible: true,
      type: 'primary'
    }
  }
};
```

## 3A. Canonical Vant JSON Example

Below is the same idea as actual JSON, not the internal TypeScript model.

This is the kind of payload Baobab Desk should save as the original authored Vant schema.

```json
{
  "name": "WorkOrder",
  "module": "field_service",
  "description": "Service operation document authored in Desk using Vant Flow.",
  "version": "1",
  "is_child_doctype": false,
  "is_stepper": false,
  "show_section_navigator": true,
  "intro_text": "Use this document to coordinate service execution and record outcomes.",
  "intro_color": "blue",
  "metadata": {
    "resource_type": "document",
    "app": "baobab-field-service",
    "autoname": "WO-{YYYY}-{#####}",
    "tenant_scoped": true,
    "track_changes": true
  },
  "sections": [
    {
      "id": "section_identity",
      "label": "Identity",
      "description": "Core business identity and routing fields",
      "columns_count": 2,
      "columns": [
        {
          "id": "identity_left",
          "fields": [
            {
              "id": "work-order-subject",
              "fieldname": "subject",
              "fieldtype": "Data",
              "label": "Subject",
              "mandatory": true,
              "indexed": true,
              "in_list_view": true,
              "unique": false,
              "virtual": false,
              "description": "Short human-readable summary"
            },
            {
              "id": "work-order-status",
              "fieldname": "status",
              "fieldtype": "Select",
              "label": "Status",
              "mandatory": true,
              "default": "Draft",
              "indexed": true,
              "in_list_view": true,
              "options": "Draft\nOpen\nIn Progress\nCompleted\nCancelled"
            },
            {
              "id": "work-order-priority",
              "fieldname": "priority",
              "fieldtype": "Select",
              "label": "Priority",
              "mandatory": true,
              "default": "Medium",
              "indexed": true,
              "in_list_view": true,
              "options": "Low\nMedium\nHigh\nUrgent"
            },
            {
              "id": "work-order-customer-name",
              "fieldname": "customer_name",
              "fieldtype": "Data",
              "label": "Customer Name",
              "mandatory": true,
              "indexed": true,
              "in_list_view": true
            }
          ]
        },
        {
          "id": "identity_right",
          "fields": [
            {
              "id": "work-order-scheduled-date",
              "fieldname": "scheduled_date",
              "fieldtype": "Date",
              "label": "Scheduled Date",
              "indexed": true,
              "in_list_view": true
            },
            {
              "id": "work-order-visit-time",
              "fieldname": "visit_time",
              "fieldtype": "Time",
              "label": "Visit Time"
            },
            {
              "id": "work-order-dispatched-at",
              "fieldname": "dispatched_at",
              "fieldtype": "Datetime",
              "label": "Dispatched At",
              "indexed": true,
              "in_list_view": true
            },
            {
              "id": "work-order-estimated-hours",
              "fieldname": "estimated_hours",
              "fieldtype": "Float",
              "label": "Estimated Hours",
              "default": 2.5
            },
            {
              "id": "work-order-team-size",
              "fieldname": "team_size",
              "fieldtype": "Int",
              "label": "Team Size",
              "default": 1
            }
          ]
        }
      ]
    },
    {
      "id": "section_relations",
      "label": "Relations",
      "description": "Relationships and lookup helpers",
      "columns_count": 2,
      "columns": [
        {
          "id": "relations_left",
          "fields": [
            {
              "id": "work-order-technician",
              "fieldname": "assigned_technician",
              "fieldtype": "Link",
              "label": "Assigned Technician",
              "options": "Technician",
              "mandatory": true,
              "indexed": true,
              "in_list_view": true,
              "virtual": false
            },
            {
              "id": "work-order-customer-asset",
              "fieldname": "customer_asset",
              "fieldtype": "Link",
              "label": "Customer Asset",
              "options": "CustomerAsset",
              "indexed": true,
              "in_list_view": true,
              "virtual": false
            },
            {
              "id": "work-order-service-template",
              "fieldname": "service_template_lookup",
              "fieldtype": "Url",
              "label": "Service Template Lookup",
              "placeholder": "Lookup remote templates",
              "virtual": true,
              "link_config": {
                "data_source": "/api/templates/search",
                "mapping": {
                  "id": "id",
                  "title": "name",
                  "description": "summary"
                },
                "filters": {
                  "active": true
                },
                "method": "GET",
                "cache": true,
                "min_query_length": 1
              }
            }
          ]
        },
        {
          "id": "relations_right",
          "fields": [
            {
              "id": "work-order-billable",
              "fieldname": "billable",
              "fieldtype": "Check",
              "label": "Billable",
              "default": true,
              "virtual": false
            },
            {
              "id": "work-order-external-reference",
              "fieldname": "external_reference",
              "fieldtype": "Data",
              "label": "External Reference",
              "indexed": true,
              "unique": true,
              "virtual": false
            },
            {
              "id": "work-order-customer-portal-password",
              "fieldname": "customer_portal_password",
              "fieldtype": "Password",
              "label": "Customer Portal Password",
              "virtual": true
            }
          ]
        }
      ]
    },
    {
      "id": "section_notes",
      "label": "Notes and Evidence",
      "columns_count": 2,
      "columns": [
        {
          "id": "notes_left",
          "fields": [
            {
              "id": "work-order-fault-description",
              "fieldname": "fault_description",
              "fieldtype": "Text",
              "label": "Fault Description",
              "mandatory": true,
              "virtual": true
            },
            {
              "id": "work-order-completion-notes",
              "fieldname": "completion_notes",
              "fieldtype": "Text Editor",
              "label": "Completion Notes",
              "virtual": true
            }
          ]
        },
        {
          "id": "notes_right",
          "fields": [
            {
              "id": "work-order-attachments",
              "fieldname": "attachments",
              "fieldtype": "Attach",
              "label": "Attachments",
              "virtual": true
            },
            {
              "id": "work-order-customer-signature",
              "fieldname": "customer_signature",
              "fieldtype": "Signature",
              "label": "Customer Signature",
              "virtual": true
            }
          ]
        }
      ]
    },
    {
      "id": "section_rows",
      "label": "Rows",
      "columns_count": 1,
      "columns": [
        {
          "id": "rows_only",
          "fields": [
            {
              "id": "work-order-checklist-json",
              "fieldname": "checklist_json",
              "fieldtype": "JSONTable",
              "label": "Checklist JSON",
              "virtual": true,
              "table_fields": [
                {
                  "id": "checklist-item-title",
                  "fieldname": "title",
                  "label": "Title",
                  "fieldtype": "Data",
                  "mandatory": true
                },
                {
                  "id": "checklist-item-done",
                  "fieldname": "done",
                  "label": "Done",
                  "fieldtype": "Check",
                  "default": false
                },
                {
                  "id": "checklist-item-notes",
                  "fieldname": "notes",
                  "label": "Notes",
                  "fieldtype": "Text"
                }
              ]
            },
            {
              "id": "work-order-line-items",
              "fieldname": "line_items",
              "fieldtype": "ChildTable",
              "label": "Line Items",
              "options": "WorkOrderLineItem",
              "virtual": false
            },
            {
              "id": "work-order-refresh-pricing",
              "fieldname": "refresh_pricing",
              "fieldtype": "Button",
              "label": "Refresh Pricing"
            }
          ]
        }
      ]
    }
  ],
  "actions": {
    "save": {
      "label": "Save Draft",
      "visible": true,
      "type": "secondary"
    },
    "submit": {
      "label": "Save",
      "visible": true,
      "type": "primary"
    }
  },
  "client_script": "frm.on('refresh', (val, frm) => { const tenant = frm.metadata?.tenant?.name || 'Unknown'; frm.set_intro('Tenant: ' + tenant, 'blue'); });"
}
```

## 4. Matching Child DocType Example

This is how a relational child doctype should be authored.

Important:

- `is_child_doctype` is `true`
- the builder does not expose `parent`, `parenttype`, `parentfield`, or `idx`
- Baobab injects those internally during generation and persistence

```ts
import type { DocumentDefinition } from 'vant-flow';

export const workOrderLineItemSchema: DocumentDefinition = {
  name: 'WorkOrderLineItem',
  module: 'field_service',
  description: 'Child row for materials and service line items.',
  is_child_doctype: true,
  sections: [
    {
      id: 'child-main',
      label: 'Main',
      columns_count: 2,
      columns: [
        {
          id: 'child-left',
          fields: [
            {
              id: 'line-item-code',
              fieldname: 'item_code',
              fieldtype: 'Data',
              label: 'Item Code',
              mandatory: true,
              indexed: true,
              in_list_view: true,
              virtual: false
            },
            {
              id: 'line-item-description',
              fieldname: 'description',
              fieldtype: 'Text',
              label: 'Description',
              mandatory: false,
              virtual: true
            }
          ]
        },
        {
          id: 'child-right',
          fields: [
            {
              id: 'line-item-quantity',
              fieldname: 'quantity',
              fieldtype: 'Float',
              label: 'Quantity',
              mandatory: true,
              default: 1,
              virtual: false
            },
            {
              id: 'line-item-rate',
              fieldname: 'rate',
              fieldtype: 'Float',
              label: 'Rate',
              mandatory: false,
              virtual: false
            }
          ]
        }
      ]
    }
  ]
};
```

## 5. The Flattened Contract Baobab Should Use

From the full Vant schema above, Baobab should derive a stable contract like this:

```json
{
  "name": "WorkOrder",
  "module": "field_service",
  "is_child_doctype": false,
  "fields": [
    {
      "fieldname": "subject",
      "fieldtype": "Data",
      "mandatory": true,
      "default": null,
      "index": true,
      "in_list_view": true,
      "unique": false,
      "virtual": false,
      "options": null
    },
    {
      "fieldname": "status",
      "fieldtype": "Select",
      "mandatory": true,
      "default": "Draft",
      "index": true,
      "in_list_view": true,
      "unique": false,
      "virtual": false,
      "options": "Draft\nOpen\nIn Progress\nCompleted\nCancelled"
    },
    {
      "fieldname": "assigned_technician",
      "fieldtype": "Link",
      "mandatory": true,
      "default": null,
      "index": true,
      "in_list_view": true,
      "unique": false,
      "virtual": false,
      "options": "Technician"
    },
    {
      "fieldname": "service_template_lookup",
      "fieldtype": "Url",
      "mandatory": false,
      "default": null,
      "index": false,
      "in_list_view": false,
      "unique": false,
      "virtual": true,
      "options": null
    },
    {
      "fieldname": "checklist_json",
      "fieldtype": "JSONTable",
      "mandatory": false,
      "default": null,
      "index": false,
      "in_list_view": false,
      "unique": false,
      "virtual": true,
      "options": null
    },
    {
      "fieldname": "line_items",
      "fieldtype": "ChildTable",
      "mandatory": false,
      "default": null,
      "index": false,
      "in_list_view": false,
      "unique": false,
      "virtual": false,
      "options": "WorkOrderLineItem"
    }
  ]
}
```

This is the contract Baobab should use to answer:

- what becomes a physical column
- what becomes JSONB
- what becomes a foreign key
- what becomes a child table relation
- what belongs in list view
- what should be generated into private and public Java artifacts

## 6. How Baobab Should Interpret Each Vant Field

The important split is not just field type. It is:

- backend meaning
- Java type
- storage strategy

### UI-only or ignored by backend generation

- `Button`
  - no persistence meaning
  - excluded from backend generation contract

### Backend-supported business fields

- `Data`
  - usually `String`
  - physical or JSONB depending on `virtual`

- `Select`
  - usually `String`
  - physical or JSONB depending on `virtual`
  - `options` carries newline-separated choices

- `Check`
  - `Boolean`
  - usually physical unless intentionally dynamic

- `Int`
  - `Integer`
  - usually physical unless intentionally dynamic

- `Float`
  - `BigDecimal`
  - usually physical unless intentionally dynamic

- `Date`
  - `LocalDate`
  - usually physical unless intentionally dynamic

- `Datetime`
  - `Instant` or `LocalDateTime`
  - usually physical unless intentionally dynamic

- `Time`
  - string-like in the current Vant/Java bridge unless a stronger time type is introduced

- `Text`
  - usually `String`
  - commonly JSONB

- `Text Editor`
  - usually `String`
  - commonly JSONB

- `Password`
  - string-like, but should normally stay dynamic or be specially handled

- `Attach`
  - dynamic payload or file reference
  - usually JSONB

- `Signature`
  - dynamic payload
  - usually JSONB

### Special Baobab semantics

- `Url`
  - this is the Vant lookup field in the current design
  - it is not a Baobab relationship field
  - it should not generate a foreign key
  - it is typically UI/dynamic

- `Link`
  - this is the real Baobab relationship field
  - `options` must point to the related Baobab resource
  - this should generate:
    - metadata fieldtype `link`
    - physical storage
    - foreign key planning
    - dual-field Java generation later if relation hydration is supported

- `JSONTable`
  - inline JSON rows inside the parent document
  - stored in JSONB
  - no child table or separate table generation

- `ChildTable`
  - true relational child document collection
  - `options` must point to a child doctype
  - this should generate:
    - parent metadata fieldtype `table`
    - child table relation planning
    - child table system fields:
      - `parent`
      - `parenttype`
      - `parentfield`
      - `idx`

## 7. The Correct Lifecycle

This is the lifecycle Baobab should implement when a developer saves a document definition in Desk.

### Step 1. Save the full Vant definition

Desk sends the authored `DocumentDefinition` JSON to Baobab.

Baobab stores it exactly as authored.

This stored form is what future editing and form rendering should use.

### Step 2. Extract the Baobab contract

Baobab flattens the Vant definition into the backend contract.

The flattening process should:

- walk sections and columns
- ignore layout wrappers
- skip UI-only fields like `Button`
- normalize legacy `Table` to `JSONTable`
- preserve:
  - `fieldname`
  - `fieldtype`
  - `options`
  - `mandatory`
  - `default`
  - `index`
  - `in_list_view`
  - `unique`
  - `virtual`
  - `is_child_doctype`

### Step 3. Interpret the contract into `BResourceDefinition`

Baobab then maps the flattened contract into runtime metadata:

- `resource_name`
- `resource_label`
- `module`
- `table_name`
- `tenant_scoped`
- `autoname`
- ordered `fields`

This is where storage becomes explicit:

- `virtual: false` normally means `physical`
- `virtual: true` normally means `jsonb`
- `Link` must still resolve to physical storage
- `ChildTable` maps to relational child behavior, not a normal scalar field

### Step 4. Register or update metadata

Baobab updates the runtime registry with the new `BResourceDefinition`.

After this point:

- list views
- document runtime
- persistence planning
- query planning
- naming
- permissions later

all operate from Baobab metadata, not directly from the raw Vant layout.

### Step 5. Generate artifacts

Baobab then uses the metadata to generate:

- `_Document.java`
- `Document.java` scaffold if missing
- `_Service.java`
- `Service.java` scaffold if missing
- Liquibase changelog

### Step 6. Run migration

Migration aligns the database:

- physical columns
- foreign keys for `Link`
- child tables for child doctypes
- relation system fields for children
- JSONB support for dynamic fields

## 8. When Baobab Should “Know” the Layout Versus the Backend Contract

This is the most important timing answer.

### Baobab should know the Vant layout at document-definition save time

That means:

- when a developer creates or edits a DocType in Desk
- not when a normal business document instance is being saved

This is a schema-authoring event, not a normal document CRUD event.

### Baobab should know the flattened backend contract immediately after extraction

That contract is what should drive:

- generation
- metadata updates
- migration planning
- child-table handling
- list-view field selection

### Runtime document save should not re-derive the schema every time

Once the definition is saved and interpreted, normal CRUD should run from the registered Baobab metadata.

That keeps runtime stable and generation deterministic.

### Does Baobab need `BaobabVantSchemaInterpreter.java`?

Not in its current form.

If the client-side extractor already produces the canonical lightweight contract, then the backend does not need a second interpreter that walks raw sections and fields using a thinner Java-side Vant model.

What the backend still needs is a small deterministic mapper:

- input: extracted Baobab contract
- output: `BResourceDefinition`

That is a different responsibility from the current `BaobabVantSchemaInterpreter`.

So the recommendation is:

- retire the current raw-Vant Java interpreter
- replace it with a narrower backend mapper from extracted contract to `BResourceDefinition`
- keep one canonical extraction algorithm, not two competing interpreters

The only reason to keep a Java-side interpreter would be if the backend itself must accept and flatten raw full Vant schema directly with no trusted pre-processing step.

If that is not required, the current class is redundant.

## 9. What the Repository Does Today

Today the repository is not fully there yet.

### Client side

The Vant helper already extracts a Baobab contract with:

- `is_child_doctype`
- `fieldname`
- `fieldtype`
- `options`
- `mandatory`
- `default`
- `index`
- `in_list_view`
- `unique`
- `virtual`

That is good and close to the right bridge.

### Server side

The server-side Java bridge is still too thin.

Current Java-side Vant models only include:

- document `name`
- document `module`
- `sections`
- per-field:
  - `id`
  - `fieldname`
  - `fieldtype`
  - `label`
  - `mandatory`
  - `defaultValue`
  - `options`
  - `description`

That means the current backend bridge does not yet understand:

- `is_child_doctype`
- `in_list_view`
- `indexed`
- `unique`
- `virtual`
- `JSONTable`
- `ChildTable`
- the newer `Url` versus `Link` distinction

### Metadata endpoint

The current metadata controller only serves already-loaded `BResourceDefinition` metadata.

It does not yet provide the missing write path that:

1. accepts a Vant document definition
2. stores the full layout
3. extracts the Baobab contract
4. produces or updates `BResourceDefinition`
5. runs generation and migration

So the answer is:

Baobab does not fully know the Vant schema lifecycle yet.
It currently knows how to serve metadata that already exists.
The authoring-to-generation bridge still needs to be implemented.

## 10. The Real Mismatch Right Now

Right now the mismatch is this:

- the docs and product direction say Vant is the source
- the client flattener is already moving in that direction
- but the backend runtime still mostly expects authored or bundled `BResourceDefinition` metadata

So today there are effectively two schema worlds:

1. the Vant authoring schema
2. the `.bresource.json` runtime schema

That duplication is exactly what we should collapse.

## 11. Recommended Canonical Direction

Baobab should standardize on this pipeline:

1. Vant `DocumentDefinition` is the authoring source
2. `extractBaobabDocumentContract(...)` becomes the canonical flattening bridge
3. backend maps that extracted contract into `BResourceDefinition`
4. runtime uses `BResourceDefinition`
5. generation and migrations are driven from `BResourceDefinition`
6. the original Vant layout remains stored for rendering and editing

That gives one source, one bridge, and one runtime metadata form.

## 11A. Definitive Baobab Metadata Passed Into Vant

The Vant form should not render in a vacuum.

Baobab should inject a definitive runtime metadata context into the renderer so `frm.metadata` becomes the stable bridge between engine core and form runtime.

Suggested shape:

```json
{
  "document_type": "WorkOrder",
  "document_name": "WO-2026-00001",
  "module": "field_service",
  "app": "baobab-field-service",
  "tenant": {
    "id": "acme",
    "name": "Acme Industries"
  },
  "current_user": {
    "id": "u-100",
    "name": "Sarah Jenkins",
    "roles": ["Field Service Manager", "System Manager"]
  },
  "permissions": {
    "read": true,
    "write": true,
    "create": true,
    "delete": false,
    "submit": true
  },
  "lifecycle": {
    "is_new": false,
    "docstatus": 0,
    "track_changes": true,
    "is_child_doctype": false
  },
  "naming": {
    "autoname": "WO-{YYYY}-{#####}"
  },
  "schema": {
    "list_view_fields": ["subject", "status", "priority", "assigned_technician"],
    "child_tables": [
      {
        "fieldname": "line_items",
        "target": "WorkOrderLineItem"
      }
    ],
    "links": [
      {
        "fieldname": "assigned_technician",
        "target": "Technician"
      },
      {
        "fieldname": "customer_asset",
        "target": "CustomerAsset"
      }
    ]
  },
  "host": {
    "mode": "form",
    "route": "/app/WorkOrder/WO-2026-00001"
  }
}
```

This metadata should be supplied:

- when a form is rendered
- when builder preview runs
- when client scripts execute

This is the correct place to expose engine-core context without polluting the authored form schema itself.

## 11B. Client Scripts Should Be Detachable and Injectable

Client scripts should not be treated as inseparable inline text inside the Vant schema.

The better model is:

- the document has a resolved active script at render time
- that script may come from storage outside the form schema
- builder preview and normal form render both receive the same resolved script

Recommended rule:

1. store scripts as Baobab-managed client-script records
2. resolve the active script for a doctype when rendering or previewing
3. inject the resolved script into the Vant renderer
4. let the developer edit the active script as a first-class artifact

Suggested stored shape:

```json
{
  "name": "WorkOrderClientScript",
  "document_type": "WorkOrder",
  "enabled": true,
  "script": "frm.on('refresh', (val, frm) => { /* ... */ });",
  "version": 3,
  "updated_by": "admin@example.com"
}
```

### Merge rule

Baobab should avoid maintaining two unrelated client script sources.

The cleanest rule is:

- the stored Baobab client script is the editable canonical script
- the renderer receives the resolved script as a plain string
- if legacy inline `client_script` exists in the Vant schema, Baobab may merge it during transition, but long term there should be one canonical active script source

That avoids confusion about whether the real script lives:

- inside the saved Vant schema
- or in a separate client script store

### Builder and runtime behavior

The same injected script should be usable in:

- builder preview
- actual form render
- document edit
- new document create

That means the runtime should resolve:

- full Vant schema
- engine metadata context
- active client script

and then feed all three into the renderer.

## 12. Practical Rule for Child Tables

For child doctypes:

- the builder only shows business fields
- Baobab injects:
  - `parent`
  - `parenttype`
  - `parentfield`
  - `idx`
- those fields are internal framework tracking fields
- they should not appear in Desk builder authoring

This is the same principle as Frappe child tables.

## 13. Short Answer

If we say it very plainly:

- the full Vant schema is what Desk authors
- the flattened Baobab contract is what generation reads
- the interpreted `BResourceDefinition` is what runtime uses

And today:

- the client side is close to the right bridge
- the server side still needs the save/update pipeline that connects Vant authoring to metadata generation
