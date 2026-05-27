Creating and scaffolding modules (Apps) in the **Baobab Framework** relies on a strict convention-over-configuration approach. Because Baobab is a "Modular Monolith," apps share the same Spring Boot JVM and PostgreSQL database, but they are physically separated by Java packages and module manifests.

To prove the framework is fully operational, we will scaffold two real-world apps: **`fleet`** (manages vehicles) and **`maintenance`** (manages servicing).

We will demonstrate:

1. Module scaffolding and manifests.
2. Cross-module communication (Hooks).
3. Background schedulers (Cron jobs).

---

### 1. How Modules are Scaffolded (The Blueprint)

In the future, a CLI (`baobab-cli new-app fleet`) will generate this, but under the hood, scaffolding simply creates a specific directory structure within the Spring Boot project and registers a `baobab-app.json` manifest. The `BaobabAppLoader` scans for these manifests on startup.

**The Directory Structure:**

```text
baobab-monolith/
├── baobab-core/                  # The Framework Engine
├── modules/                      
│   ├── fleet/                    # APP 1: Fleet Management
│   │   ├── baobab-app.json       # App Manifest
│   │   ├── doctypes/             # JSON Schemas
│   │   │   └── Vehicle.json
│   │   └── src/main/java/com/baobab/fleet/
│   │       ├── services/         # Custom Business Logic
│   │       └── tasks/            # Background Schedulers
│   │
│   └── maintenance/              # APP 2: Maintenance (Depends on Fleet)
│       ├── baobab-app.json
│       ├── doctypes/
│       │   └── ServiceOrder.json
│       └── src/main/java/com/baobab/maintenance/
│           ├── hooks/            # Listens to Fleet events
│           └── services/

```

---

### 2. App 1: Fleet Management (`fleet`)

This app defines the core `Vehicle` DocType and includes a background scheduler to check for expiring licenses.

#### A. The Manifest (`modules/fleet/baobab-app.json`)

This tells Spring Boot to component-scan `com.baobab.fleet`.

```json
{
  "app_name": "fleet",
  "app_title": "Fleet Management",
  "base_package": "com.baobab.fleet",
  "version": "1.0.0",
  "dependencies": ["baobab_core"]
}

```

#### B. The DocType Schema (`Vehicle.json`)

```json
{
  "name": "Vehicle",
  "naming_series": "VHL-.YYYY.-",
  "fields": [
    { "fieldname": "license_plate", "fieldtype": "Data", "reqd": true },
    { "fieldname": "odometer", "fieldtype": "Int", "label": "Odometer (km)" },
    { "fieldname": "license_expiry", "fieldtype": "Date", "label": "License Expiry Date" }
  ]
}

```

#### C. Background Task / Scheduler (The Multi-Tenant Challenge)

In standard Spring Boot, `@Scheduled` runs without an HTTP Request, meaning there is no `TenantContext` or API Key. In Baobab, a scheduled task **must iterate over all active tenants** to ensure data isolation.

```java
package com.baobab.fleet.tasks;

import com.baobab.core.db.BaobabDB;
import com.baobab.core.security.TenantContext;
import com.baobab.core.services.TenantManager;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import lombok.extern.slf4j.Slf4j;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

@Component
@Slf4j
public class VehicleLicenseScheduler {

    private final BaobabDB db;
    private final TenantManager tenantManager;

    public VehicleLicenseScheduler(BaobabDB db, TenantManager tenantManager) {
        this.db = db;
        this.tenantManager = tenantManager;
    }

    // Runs every day at Midnight
    @Scheduled(cron = "0 0 0 * * ?")
    public void checkExpiringLicenses() {
        List<String> tenants = tenantManager.getAllActiveTenants();

        for (String tenantId : tenants) {
            // 1. Set Context for the background thread
            TenantContext.set(tenantId);
            
            try {
                // 2. Query utilizing the "Superpower" JSONB fetcher
                String sql = "SELECT name, license_plate FROM tabVehicle WHERE additional_data->>'license_expiry' = ?";
                List<Map<String, Object>> expiringVehicles = db.sql(sql, LocalDate.now().plusDays(7).toString());

                for (Map<String, Object> v : expiringVehicles) {
                    log.warn("[Tenant: {}] Vehicle {} license expires in 7 days!", tenantId, v.get("license_plate"));
                    // baobab.notify.send(...) logic here
                }
            } finally {
                // 3. ALWAYS clear context to prevent thread leakage
                TenantContext.clear(); 
            }
        }
    }
}

```

---

### 3. App 2: Maintenance (`maintenance`)

This app extends the functionality of Fleet without modifying Fleet's code. It listens for when a vehicle's odometer exceeds a threshold.

#### A. The Manifest (`modules/maintenance/baobab-app.json`)

Notice the dependency on `fleet`.

```json
{
  "app_name": "maintenance",
  "base_package": "com.baobab.maintenance",
  "dependencies": ["baobab_core", "fleet"]
}

```

#### B. The DocType Schema (`ServiceOrder.json`)

```json
{
  "name": "Service Order",
  "naming_series": "SVC-.YYYY.-",
  "fields": [
    { "fieldname": "vehicle", "fieldtype": "Link", "options": "Vehicle", "reqd": true },
    { "fieldname": "issue_description", "fieldtype": "Text" },
    { "fieldname": "status", "fieldtype": "Select", "options": "Pending\nIn Progress\nCompleted" }
  ]
}

```

#### C. Inter-Module Communication (The Hook)

When a user updates the odometer of a `Vehicle` in the Desk UI, the Fleet module executes standard CRUD. The `HookManager` detects this annotated method in the Maintenance app and executes it.

```java
package com.baobab.maintenance.hooks;

import com.baobab.core.hooks.BaobabHook;
import com.baobab.core.hooks.HookEvent;
import com.baobab.core.db.BaobabDB;
import com.baobab.fleet.model.Vehicle; // Generated by Baobab Engine
import org.springframework.stereotype.Component;
import lombok.extern.slf4j.Slf4j;
import java.util.UUID;

@Component
@Slf4j
public class FleetMaintenanceHooks {

    private final BaobabDB db;

    public FleetMaintenanceHooks(BaobabDB db) {
        this.db = db;
    }

    // Listens to the 'Vehicle' DocType from the Fleet app
    @BaobabHook(doctype = "Vehicle", event = HookEvent.AFTER_SAVE)
    public void autoCreateServiceOrder(Vehicle vehicle) {
        
        // Custom Logic: If odometer crosses 10,000km, auto-generate a Service Order
        if (vehicle.getOdometer() != null && vehicle.getOdometer() >= 10000) {
            
            // Check if an open service order already exists to prevent duplicates
            String checkSql = "SELECT id FROM tabService_Order WHERE vehicle = ? AND status = 'Pending'";
            if (db.sql(checkSql, vehicle.getId()).isEmpty()) {
                
                log.info("Vehicle {} crossed 10k km. Generating Service Order.", vehicle.getLicensePlate());
                
                // Create new Service Order via BaobabDB generic insert (or use BaseService)
                db.insert("Service Order", Map.of(
                    "id", UUID.randomUUID(),
                    "vehicle", vehicle.getId(),
                    "issue_description", "Scheduled 10k km Maintenance",
                    "status", "Pending"
                ));
            }
        }
    }
}

```

---

### 4. Testing the System: The "Proof of Life" Execution

If you start your Spring Boot application with these two apps inside the `modules/` directory, here is exactly what happens to prove the architecture is working:

#### Step 1: Startup & Auto-Migration

1. Spring Boot starts. `BaobabAppLoader` finds `fleet` and `maintenance` manifests.
2. `BaobabMigrationService` reads `Vehicle.json` and `ServiceOrder.json` and executes `CREATE TABLE tabVehicle` and `CREATE TABLE tabService_Order`.
3. `BaobabHookProcessor` scans the beans, finds `@BaobabHook` on `autoCreateServiceOrder()`, and maps it to the `Vehicle` lifecycle in the `HookManager`.

#### Step 2: The API Request (Triggering the Flow)

You simulate a UI save from Vant-Flow (Angular) via cURL:

```bash
curl -X POST http://localhost:8080/api/resource/Vehicle \
-H "X-Baobab-API-Key: my-tenant-key" \
-H "Content-Type: application/json" \
-d '{"license_plate": "ZIM-1234", "odometer": 10500}'

```

#### Step 3: The Lifecycle Execution

1. **Controller:** `BaobabResourceController` receives the JSON.
2. **Security:** `BaobabApiKeyFilter` intercepts the request, identifies the tenant, and sets `TenantContext.set("tenant_org_1")`.
3. **Core Save:** `BaseService` validates the schema, generates name `VHL-2026-0001`, and inserts the row into `tabVehicle`.
4. **Hook Triggered:** `BaseService` fires `HookEvent.AFTER_SAVE`.
5. **Cross-Module Logic:** The `FleetMaintenanceHooks` in the Maintenance App catches the event. It sees `odometer > 10000` and executes `db.insert("Service Order", ...)`.

#### Step 4: Verification

To prove the hook worked, fetch the Service Orders:

```bash
curl -X GET http://localhost:8080/api/resource/Service_Order \
-H "X-Baobab-API-Key: my-tenant-key"

```

**Response:**

```json
[
  {
    "name": "SVC-2026-0001",
    "vehicle": "uuid-of-vhl-0001",
    "status": "Pending",
    "issue_description": "Scheduled 10k km Maintenance"
  }
]

```

### Summary of the Scaffolding Architecture

By scaffolding these two apps, you prove that:

* **The Core is Decoupled:** The Fleet app has zero Java imports or knowledge of the Maintenance app.
* **The Database is Dynamic:** You didn't write `@Entity` or Spring Data Repositories for `Vehicle` or `ServiceOrder`.
* **Background Tasks are Safe:** The `VehicleLicenseScheduler` proves that your server can run unattended cron jobs while strictly maintaining multi-tenant data boundaries.