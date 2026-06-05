Perfect. Let’s refresh the whole mental model properly and connect every moving piece together clearly.

There are **2 separate concepts** in Baobab:

1. **Document** → the *doctype definition/configuration*
   Example: `"Loan"` itself.

2. **DocumentRecord** → the actual user data row
   Example: Loan #LN-0001 for John.

And then:

* `BaobabDocument` = DTO/business object developers work with.
* `AbsDocumentService` = lifecycle + persistence orchestrator.
* `HookManager` = external app extensibility.
* `DbRepository` = persistence layer.
* `Document metadata` = UI/layout/fields/permissions config.

---

# PART 1 — A NEW LOAN DOCUMENT IS CREATED

(Meaning: someone creates the Loan doctype itself)

This is NOT a customer loan.

This is:

> “Create a new doctype called Loan.”

Equivalent to Frappe:

* Creating a new DocType.

---

# STEP-BY-STEP FLOW

---

# 1. Developer or Admin Creates Loan Meta

A developer creates:

```json
{
  "name": "Loan",
  "fields": [
    {
      "fieldname": "customerName",
      "fieldtype": "Data"
    },
    {
      "fieldname": "amount",
      "fieldtype": "Currency"
    },
    {
      "fieldname": "status",
      "fieldtype": "Select"
    }
  ]
}
```

This becomes stored in:

```java
Document
```

entity.

---

# 2. A `Document` Entity Is Saved

This entity represents the doctype definition.

Example DB row:

```json
{
  "id": 10,
  "name": "Loan",
  "metadata": {
    "fields": [...]
  },
  "config": {
    "allowRename": true
  }
}
```

This means:

✅ Loan doctype now exists.

But:

❌ No actual loan records exist yet.

---

# 3. AppManager Loads Installed Apps

At startup:

```java
AppManager.boot()
```

runs.

It:

* loads all `AppModule`
* loads their `Document`
* loads their hooks
* registers services
* registers APIs
* registers metadata

---

# 4. LoanDocument Class Exists

Developer already has:

```java
public class LoanDocument extends BaobabDocument {
    private String customerName;
    private BigDecimal amount;
    private String status;
}
```

This is NOT persisted directly.

It is:

* a DTO
* a business object
* developer-facing API

---

# 5. LoanService Exists

```java
@Service
public class LoanService extends AbsDocumentService<LoanDocument> {

    public LoanService(
        DbRepository repository,
        HookManager hookManager,
        DtoMapper mapper
    ) {
        super(repository, hookManager, LoanDocument.class, mapper);
    }
}
```

This becomes registered automatically as a Spring bean.

---

# 6. Service Registry Registers It

During boot:

```java
DocumentServiceRegistry
```

finds:

```java
LoanService
```

and maps it to:

```java
LoanDocument
```

Example internal registry:

```java
Map<Class<? extends BaobabDocument>,
    AbsDocumentService<?>>
```

Result:

```java
LoanDocument.class -> LoanService bean
```

---

# 7. Hooks Are Loaded

`HookLoader` reads:

```json
{
  "LoanDocument": {
    "afterCreate": [
      "com.analytics.LoanAnalyticsHook"
    ]
  }
}
```

and stores into:

```java
HookRegistry
```

---

# 8. Loan Document Is Now “Installed”

At this point:

✅ Metadata exists
✅ DTO exists
✅ Service exists
✅ Hooks exist
✅ APIs can be auto-generated
✅ UI renderer can render forms dynamically

The Loan doctype is now part of the system.

---

# PART 2 — A NEW LOAN RECORD IS CREATED

(Actual customer loan)

NOW we create:

```text
Loan #LN-0001
Customer: John
Amount: 500
```

THIS becomes a:

```java
DocumentRecord
```

---

# STEP-BY-STEP FLOW

---

# 1. UI Requests Empty Loan Form

Frontend asks:

```http
GET /api/document/Loan/meta
```

Backend returns metadata from:

```java
Document.metadata
```

Example:

```json
{
  "fields": [
    {
      "fieldname": "customerName",
      "type": "Data"
    }
  ],
  "layout": [...]
}
```

Frontend renders form dynamically.

---

# 2. User Fills Form

User enters:

```json
{
  "customerName": "John",
  "amount": 500,
  "status": "Draft"
}
```

---

# 3. Frontend Calls Create API

```http
POST /api/document/Loan
```

Body:

```json
{
  "customerName": "John",
  "amount": 500,
  "status": "Draft"
}
```

---

# 4. Core Resolves Document Type

Core sees:

```text
Loan
```

and resolves:

```java
LoanDocument.class
```

using registry.

---

# 5. Core Instantiates LoanDocument

```java
LoanDocument doc = new LoanDocument();
```

Then maps incoming JSON:

```java
doc.setCustomerName("John");
doc.setAmount(500);
```

---

# 6. Service Is Resolved

Core gets:

```java
LoanService
```

from:

```java
DocumentServiceRegistry
```

---

# 7. `save(doc)` Is Called

```java
loanService.save(doc)
```

NOW the important lifecycle starts.

---

# 8. BEFORE_SAVE Hooks Fire

Inside:

```java
AbsDocumentService.save()
```

```java
hookManager.fire(
    "LoanDocument",
    HookEvents.BEFORE_SAVE,
    doc
);
```

External hooks run.

---

# 9. Service Lifecycle Methods Run

```java
beforeValidate(doc)
validate(doc)
beforeSave(doc)
```

These are overridden by developers if needed.

---

# 10. DTO → Entity Mapping Happens

Mapper converts:

```java
LoanDocument
```

into:

```java
DocumentRecord
```

---

# 11. Entity Looks Like This

```json
{
  "document": {
    "name": "Loan"
  },
  "data": {
    "customerName": "John",
    "amount": 500,
    "status": "Draft"
  },
  "meta": {
    "workflowState": "Draft"
  }
}
```

Stored in PostgreSQL JSONB.

---

# 12. DbRepository Persists It

```java
repository.save(record)
```

uses:

```java
EntityManager.persist()
```

---

# 13. Database Generates ID

Now record becomes:

```json
{
  "id": 1001
}
```

---

# 14. Entity → DTO Sync Happens

```java
doc.loadFromEntity(record)
```

Now:

```java
doc.getId() == 1001
```

---

# 15. AFTER_CREATE Hooks Fire

```java
hookManager.fire(
    "LoanDocument",
    HookEvents.AFTER_CREATE,
    doc
);
```

Examples:

* notifications
* analytics
* audit
* workflows
* realtime updates

---

# 16. Save Returns Final DTO

Now caller gets:

```java
LoanDocument
```

fully hydrated.

---

# FINAL ARCHITECTURE RELATIONSHIP

# Document

Represents:

* doctype definition
* fields
* layouts
* permissions
* metadata

Equivalent:

* Frappe DocType

---

# DocumentRecord

Represents:

* actual row/data instance

Equivalent:

* actual document row

---

# BaobabDocument

Represents:

* typed business DTO developers use

Equivalent:

* frappe.get_doc()

---

# AbsDocumentService

Represents:

* business lifecycle
* save/delete/load logic
* validation
* hook orchestration

Equivalent:

* Frappe controller

---

# HookManager

Represents:

* app extensibility
* external integrations

Equivalent:

* hooks.py in Frappe

---

# DbRepository

Represents:

* low-level persistence layer

Equivalent:

* frappe.db

---

# AppManager

Represents:

* installed app loader

Equivalent:

* Frappe installed apps loader

---

# DocumentServiceRegistry

Represents:

* mapping:
  Document DTO ↔ Service

Equivalent:

* dynamic controller resolver

---

# HookRegistry

Represents:

* mapping:
  Document + Event → Hooks

Equivalent:

* hooks registry in Frappe
