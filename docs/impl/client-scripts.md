# Baobab Client Scripts

Baobab client scripts are persisted per document and returned as part of the document form runtime bundle. They are the backend contract for a future desk-side script editor and form injection flow, similar in spirit to client/form scripts.

## What Is Persisted

Client scripts are stored as framework-managed `ClientScript` documents in table `tabClientScript`.

Persisted fields:

- `document_type`: the target document
- `script`: the actual script source
- `enabled`: whether the script should be injected at runtime
- `script_version`: optional version string
- `metadata`: optional extra JSON payload stored in `additional_data`

## API Contracts

### Save or update a client script

`PUT /api/core/document/{documentType}/client-script`

Request body:

```json
{
  "script": "frm.on('refresh', (value, frm) => frm.set_intro('Ready', 'blue'));",
  "enabled": true,
  "version": "3",
  "metadata": {
    "preview_mode": true
  }
}
```

Response body:

```json
{
  "script": "frm.on('refresh', (value, frm) => frm.set_intro('Ready', 'blue'));",
  "enabled": true,
  "version": "3",
  "metadata": {
    "preview_mode": true
  }
}
```

### Fetch the persisted script only

`GET /api/core/document/{documentType}/client-script`

Behavior:

- returns `200` with the saved definition if one exists
- returns `404` if no client script is saved yet for that document

### Fetch the form runtime bundle

`GET /api/core/document/{documentType}/form-runtime`

Response body:

```json
{
  "document_type": "Task",
  "document_schema": {
    "resource_name": "Task"
  },
  "client_script": {
    "script": "frm.on('refresh', (value, frm) => frm.set_intro('Ready', 'blue'));",
    "enabled": true,
    "version": "3",
    "metadata": {
      "preview_mode": true
    }
  },
  "script_editor": {
    "provider": "vant-monaco",
    "language": "javascript",
    "runtime_api": "frm",
    "autocomplete": true,
    "preview_supported": true
  }
}
```

## Runtime Handling

When the desk requests `/form-runtime`, the engine:

1. loads the document schema from the metadata registry
2. looks up the persisted `ClientScript` document for that document type
3. returns the runtime descriptor bundle
4. if no script exists, returns a disabled fallback script definition in the runtime bundle

The saved script is cache-backed through the Baobab cache layer, scoped by tenant.

## Enable / Disable Behavior

Yes, a client script can be enabled or disabled by setting `enabled`.

When `enabled = true`:

- the runtime bundle returns the script as active
- the desk/frontend should inject and execute it for that document form

When `enabled = false`:

- the script record still exists
- the runtime bundle returns the script definition with `enabled: false`
- the desk/frontend should not inject or execute it
- this allows safe temporary deactivation without deleting the script source

## Engine Responsibility Boundary

Baobab backend responsibility:

- persist the script
- scope it to the selected document
- keep it tenant-safe
- expose a stable runtime contract
- describe the editor/runtime hints the desk needs

Desk/frontend responsibility:

- load `/form-runtime`
- initialize the editor using `script_editor`
- inject the script only when `client_script.enabled` is `true`
- support preview/dev-mode behavior using the provided runtime descriptor
