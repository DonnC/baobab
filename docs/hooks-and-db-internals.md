# Baobab Internals: Hooks & Database Lifecycle

This document explains the core workings of Baobab’s event-driven architecture and how dynamic documents are physically stored in the database.

---

## 1. The Ultimate Hybrid Hook Strategy

Baobab provides developers with total control over Synchronous (blocking) and Asynchronous (fire-and-forget) events via a dual-hook strategy.

### Layer 1: Synchronous (Blocking) Hooks
These hooks execute in the **exact same database transaction** as the document save operation. If they throw a `RuntimeException`, the save rolls back perfectly.

* **How to define code-driven hooks:** Implement a method annotated with `@BaobabHook`.
* **How to define config-driven hooks:** Register the hooks via a `hooks.json` mapping.
* **Execution:** The `HookManager` resolves these definitions, loads the relevant Spring Beans from the DI container, and executes them synchronously via the `DocumentHook` interface (`(BaobabDocument doc, HookContext ctx) -> void`).

Example:
```java
@Component
public class AccountsFleetBroker {
    @BaobabHook(resource = "Vehicle", event = HookEvent.AFTER_SAVE)
    public void createAssetLedger(BaobabDocument doc, HookContext ctx) {
        // Runs in the exact same transaction! If this fails, the Vehicle doesn't save.
    }
}
```

### Layer 2: Asynchronous (Fire and Forget) Hooks
For background processing, emailing, or heavy analytics, hooks should not block the user interface.
* **Execution:** Use the `JobManager` to push the payload to the `baobab_job` queue. 
* The hook completes instantly, and a background `@Scheduled` JobWorker processes it. This suppresses downstream failures and protects the core transaction.

Example:
```java
public class LoanNotificationHook implements DocumentHook {
    @Override
    public void run(BaobabDocument doc, HookContext ctx) {
        // Fire and Forget!
        jobManager.enqueue("emailService", "sendLoanAlert", Map.of("loan_id", doc.getName())); 
    }
}
```

---

## 2. The Database Journey: From Definition to Persistence

How does a dynamically defined application manifest into physical PostgreSQL records?

### Step 1: Definition
A developer creates an application (e.g., `fleet`) and defines the `Vehicle` metadata via the Builder (or JSON). At boot time, Baobab loads this into memory as a `BResourceDefinition`.

### Step 2: Schema Sync via Liquibase
The `BaobabGeneratorService` checks if `tabVehicle` exists in Postgres. If not, it uses Liquibase to instantly generate physical tables dynamically.

The resulting table is a hybrid of static and dynamic columns:
```sql
CREATE TABLE tabVehicle (
    -- 1. Standard System Fields
    id UUID PRIMARY KEY,
    name VARCHAR(140) UNIQUE,
    tenant_id VARCHAR(140),
    docstatus INTEGER, -- 0=Draft, 1=Submitted, 2=Cancelled
    
    -- 2. Physical Business Fields (Indexed for fast querying)
    license_plate VARCHAR(255),
    
    -- 3. The Magic Extension Column (For infinite flexibility)
    additional_data JSONB NOT NULL
);
```

### Step 3: Persistence (`BaobabDB.save()`)
When a user clicks 'Save' on a Vant Flow frontend, the `POST /api/resource/Vehicle` mapping catches the JSON payload map.

`BaobabDB` processes the generic Map input. It correctly pulls out the values bound to physical columns (like `license_plate`) and packs the remaining infinite dynamic fields (e.g., `color`, `gps_tracker_id`) directly into the `additional_data` JSONB map.

```sql
INSERT INTO tabVehicle (id, name, tenant_id, docstatus, license_plate, additional_data) 
VALUES (
    'cda-1234...', 
    'VHL-2026-0001', 
    'default', 
    0, 
    'ABC-1234', 
    '{"tracker_uuid": "G-9812", "color": "Red"}'::jsonb
);
```

**Architectural Benefit:**
This hybrid architecture allows developers to rapidly add new ad-hoc fields to their forms. Because they land safely in `additional_data`, the application never has to pause to run sluggish `ALTER TABLE` schema shifts. However, if a developer explicitly defines a search column in the metadata, the Sync Engine ensures it gets stripped out and promoted into a highly performant native PostgreSQL column.
