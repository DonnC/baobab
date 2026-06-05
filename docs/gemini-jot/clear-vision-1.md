I hear you. Let’s strip away the noise and return to the "Original Vision" of Baobab. You are building a **High-Productivity Java ERP Framework**. It must feel like a "Spring Boot version of Frappe"—where the framework handles the plumbing (Security, REST, Events, Background Jobs) so that the developer only cares about Metadata and Business Logic.

Here is the cohesive orchestration of the Baobab Core.

---

## 1. The Core Infrastructure (Single Source of Truth)

Every "Module" (App) you create is a JAR. The **Baobab Engine** acts as the orchestrator.

### A. The Schema for Modules and Apps

To manage this, we need a registry that tracks what is installed.

| Table | Purpose |
| --- | --- |
| `baobab_app` | Identity of the module (e.g., `fleet`, `accounts`). |
| `baobab_doctype` | The metadata JSON for every document. |
| `baobab_api_key` | Stores `client_id`, `hashed_secret`, and assigned `roles` for external systems. |

---

## 2. Default REST API & Security Integration

You don't write controllers for every DocType. Baobab comes with a **Generic Document Controller** out of the box.

### A. Spring Security & API Access

We integrate Spring Security to handle both Session (UI) and API Key/Secret (External).

1. **Authentication:** A `BaobabSecurityFilter` checks for `X-API-Key` and `X-API-Secret`.
2. **Authorization:** We use a custom `@PreAuthorize` check that queries Baobab metadata.

```java
@RestController
@RequestMapping("/api/resource")
public class BaobabDocController {

    @GetMapping("/{doctype}/{name}")
    @PreAuthorize("@baobabSecurity.canRead(#doctype)")
    public ResponseEntity<BaseBResource> getDoc(@PathVariable String doctype, @PathVariable String name) {
        return ResponseEntity.ok(baobab.getDoc(doctype, name));
    }

    @PostMapping("/{doctype}")
    @PreAuthorize("@baobabSecurity.canCreate(#doctype)")
    public ResponseEntity<BaseBResource> createDoc(@PathVariable String doctype, @RequestBody Map<String, Object> data) {
        BaseBResource doc = baobab.newDoc(doctype, data);
        doc.insert();
        return ResponseEntity.ok(doc);
    }
}

```

---

## 3. The Baobab Event Bus (Cross-Module Hooks)

This is how the **Accounts** app "listens" to the **Fleet** app without a hard dependency. Every action in Baobab triggers a `BaobabDocEvent`.

### A. The Base Event Class

```java
public class BaobabDocEvent extends ApplicationEvent {
    private final String doctype;
    private final String action; // e.g., "BEFORE_INSERT", "AFTER_SAVE"
    private final BaseBResource doc;

    public BaobabDocEvent(Object source, String doctype, String action, BaseBResource doc) {
        super(source);
        this.doctype = doctype;
        this.action = action;
        this.doc = doc;
    }
    // Getters...
}

```

### B. The Accounts Hook (Subscriber)

```java
@Component
public class FleetModuleHookListener {

    @EventListener(condition = "#event.doctype == 'Vehicle' && #event.action == 'AFTER_INSERT'")
    public void onVehicleCreated(BaobabDocEvent event) {
        Vehicle doc = (Vehicle) event.getDoc();
        if ("Hybrid".equals(doc.getFuelType())) {
            // Business Logic: Create Tax Incentive in Accounts
        }
    }
}

```

---

## 4. Background Jobs & Notifications

Baobab includes a **Job Queue** and **Notification Engine** as core services.

* **Background Jobs:** We use Spring's `@Scheduled` for polling and an internal `baobab_job` table to track execution.
* **Notifications:** A standard template engine (like Thymeleaf or Mustache) is stored in the metadata.

```java
// Example: Sending a notification after a vehicle is added
public void afterInsert() {
    baobab.getService(NotificationService.class)
          .sendTemplate("New Vehicle Added", "vehicle_alert_email", this);
}

```

---

## 5. Naming Rules & Document Lifecycle

The Core manages the ID generation based on the metadata `naming_rule`.

1. **Naming Engine:** Before `INSERT`, it parses `VHL-.YYYY.-.#####`. It finds the year and the sequence and sets the `name` field.
2. **Lifecycle Hooks:**
* `validate()`: Runs before save.
* `before_save()`: Logic before DB commit.
* `after_save()`: Triggers the **BaobabDocEvent** and any Background Jobs.



---

## 6. Local Testing & Deployment

### Deployment

Baobab is a **Fat JAR**. You build it with Maven, and it includes all module JARs in the classpath. You deploy it to a Linux server, and the Core automatically:

1. Scans for metadata.
2. Runs the `SchemaMigrator` to update Postgres tables.
3. Starts the Background Workers.

### Local Testing

We use **TestContainers** to spin up a real Postgres.

```java
@SpringBootTest
class FleetTest {
    @Test
    void testVehicleIncentive() {
        Vehicle v = baobab.newDoc("Vehicle");
        v.setFuelType("Hybrid");
        v.insert(); // This should trigger the Accounts hook
        
        // Assert that an account entry was created
    }
}

```

---

## Summary of the "Clear Vision"

* **REST API:** Generic, security-aware, and metadata-driven.
* **Security:** Integrated with Spring Security (Roles/Perms stored in Baobab Metadata).
* **Events:** Spring `ApplicationEvent` used for decoupled hooks.
* **Jobs:** Built-in table-based queue for reliability.
* **Reports:** Built-in SQL engine that respects `tenant_id` automatically.

---

I hear you. Let’s strip away the noise and return to the "Original Vision" of Baobab. You are building a **High-Productivity Java ERP Framework**. It must feel like a "Spring Boot version of Frappe"—where the framework handles the plumbing (Security, REST, Events, Background Jobs) so that the developer only cares about Metadata and Business Logic.

Here is the cohesive orchestration of the Baobab Core.

---

## 1. The Core Infrastructure (Single Source of Truth)

Every "Module" (App) you create is a JAR. The **Baobab Engine** acts as the orchestrator.

### A. The Schema for Modules and Apps

To manage this, we need a registry that tracks what is installed.

| Table | Purpose |
| --- | --- |
| `baobab_app` | Identity of the module (e.g., `fleet`, `accounts`). |
| `baobab_doctype` | The metadata JSON for every document. |
| `baobab_api_key` | Stores `client_id`, `hashed_secret`, and assigned `roles` for external systems. |

---

## 2. Default REST API & Security Integration

You don't write controllers for every DocType. Baobab comes with a **Generic Document Controller** out of the box.

### A. Spring Security & API Access

We integrate Spring Security to handle both Session (UI) and API Key/Secret (External).

1. **Authentication:** A `BaobabSecurityFilter` checks for `X-API-Key` and `X-API-Secret`.
2. **Authorization:** We use a custom `@PreAuthorize` check that queries Baobab metadata.

```java
@RestController
@RequestMapping("/api/resource")
public class BaobabDocController {

    @GetMapping("/{doctype}/{name}")
    @PreAuthorize("@baobabSecurity.canRead(#doctype)")
    public ResponseEntity<BaseBResource> getDoc(@PathVariable String doctype, @PathVariable String name) {
        return ResponseEntity.ok(baobab.getDoc(doctype, name));
    }

    @PostMapping("/{doctype}")
    @PreAuthorize("@baobabSecurity.canCreate(#doctype)")
    public ResponseEntity<BaseBResource> createDoc(@PathVariable String doctype, @RequestBody Map<String, Object> data) {
        BaseBResource doc = baobab.newDoc(doctype, data);
        doc.insert();
        return ResponseEntity.ok(doc);
    }
}

```

---

## 3. The Baobab Event Bus (Cross-Module Hooks)

This is how the **Accounts** app "listens" to the **Fleet** app without a hard dependency. Every action in Baobab triggers a `BaobabDocEvent`.

### A. The Base Event Class

```java
public class BaobabDocEvent extends ApplicationEvent {
    private final String doctype;
    private final String action; // e.g., "BEFORE_INSERT", "AFTER_SAVE"
    private final BaseBResource doc;

    public BaobabDocEvent(Object source, String doctype, String action, BaseBResource doc) {
        super(source);
        this.doctype = doctype;
        this.action = action;
        this.doc = doc;
    }
    // Getters...
}

```

### B. The Accounts Hook (Subscriber)

```java
@Component
public class FleetModuleHookListener {

    @EventListener(condition = "#event.doctype == 'Vehicle' && #event.action == 'AFTER_INSERT'")
    public void onVehicleCreated(BaobabDocEvent event) {
        Vehicle doc = (Vehicle) event.getDoc();
        if ("Hybrid".equals(doc.getFuelType())) {
            // Business Logic: Create Tax Incentive in Accounts
        }
    }
}

```

---

## 4. Background Jobs & Notifications

Baobab includes a **Job Queue** and **Notification Engine** as core services.

* **Background Jobs:** We use Spring's `@Scheduled` for polling and an internal `baobab_job` table to track execution.
* **Notifications:** A standard template engine (like Thymeleaf or Mustache) is stored in the metadata.

```java
// Example: Sending a notification after a vehicle is added
public void afterInsert() {
    baobab.getService(NotificationService.class)
          .sendTemplate("New Vehicle Added", "vehicle_alert_email", this);
}

```

---

## 5. Naming Rules & Document Lifecycle

The Core manages the ID generation based on the metadata `naming_rule`.

1. **Naming Engine:** Before `INSERT`, it parses `VHL-.YYYY.-.#####`. It finds the year and the sequence and sets the `name` field.
2. **Lifecycle Hooks:**
* `validate()`: Runs before save.
* `before_save()`: Logic before DB commit.
* `after_save()`: Triggers the **BaobabDocEvent** and any Background Jobs.



---

## 6. Local Testing & Deployment

### Deployment

Baobab is a **Fat JAR**. You build it with Maven, and it includes all module JARs in the classpath. You deploy it to a Linux server, and the Core automatically:

1. Scans for metadata.
2. Runs the `SchemaMigrator` to update Postgres tables.
3. Starts the Background Workers.

### Local Testing

We use **TestContainers** to spin up a real Postgres.

```java
@SpringBootTest
class FleetTest {
    @Test
    void testVehicleIncentive() {
        Vehicle v = baobab.newDoc("Vehicle");
        v.setFuelType("Hybrid");
        v.insert(); // This should trigger the Accounts hook
        
        // Assert that an account entry was created
    }
}

```

---

## Summary of the "Clear Vision"

* **REST API:** Generic, security-aware, and metadata-driven.
* **Security:** Integrated with Spring Security (Roles/Perms stored in Baobab Metadata).
* **Events:** Spring `ApplicationEvent` used for decoupled hooks.
* **Jobs:** Built-in table-based queue for reliability.
* **Reports:** Built-in SQL engine that respects `tenant_id` automatically.

---

Yes, exactly. We are aligned on that specific **"Generation-Extension"** pattern. This is a classic software engineering strategy (often seen in tools like Protocol Buffers or older ORMs like Cayenne) to balance the speed of auto-generation with the flexibility of custom coding.

By splitting the model into a "Private" (Auto-gen) and "Public" (Custom) class, we ensure that when a user drags a new field onto the UI in 2026, the generator can overwrite the `_Vehicle.java` file without deleting the custom business logic you wrote in `Vehicle.java`.

### 1. The Scaffolding Blueprint

Here is how those four components look in practice for a **Fleet** module.

#### I. The Models (The Split)

* **`_Vehicle.java` (Private/Internal):**
The Core "Engine" manages this. It contains all the fields from the DB columns.
```java
@MappedSuperclass
public abstract class _Vehicle extends BaseBResource {
    private String licensePlate;
    private String fuelType;
    // Auto-generated getters and setters
}

```


* **`Vehicle.java` (Public/Custom):**
This is where the developer lives. It’s empty by default but ready for your magic.
```java
@Entity
@Table(name = "tabVehicle")
public class Vehicle extends _Vehicle {
    // Dev adds custom methods here, e.g.
    public boolean isElectric() {
        return "Electric".equals(getFuelType());
    }
}

```



#### II. The Service/Controller (Business Logic)

* **`VehicleService.java`**:
The service layer handles the "How."
```java
@Service
public class VehicleService extends BaseService<Vehicle> {
    @Override
    public void beforeInsert(Vehicle doc) {
        // Dev adds custom validation here
        if (doc.getLicensePlate() == null) throw new BaobabException("Plate required");
    }
}

```



#### III. The UI Logic (The Frontend)

* **`vehicle.js`**:
Scaffolded automatically to allow UI-side hooks.
```javascript
baobab.ui.form.on('Vehicle', {
    refresh: function(frm) {
        console.log("Vehicle form loaded!");
    },
    fuel_type_on_change: function(frm) {
        if (frm.doc.fuel_type === 'Electric') {
            frm.set_df_property('charging_status', 'hidden', 0);
        }
    }
});

```



---

### 2. Pros and Cons of this Approach

| Feature | **Pros (The Wins)** | **Cons (The Trade-offs)** |
| --- | --- | --- |
| **Separation of Concerns** | The "Engine" can't break your custom code. You can update the framework/DocType safely. | **Complexity**: You have two files for every model, which can clutter the project structure. |
| **Type Safety** | Since `Vehicle` is a real Java class, the compiler catches errors if you rename a field. | **Hot Reloading**: Every change to a field requires a re-compile/restart (unless using JRebel/Spring DevTools). |
| **Developer Experience** | Feels like "Real Java." You get IDE autocomplete and full debugging for custom logic. | **Learning Curve**: New devs need to understand *where* to put code (don't touch the `_` class!). |
| **Scalability** | Standard Spring Boot patterns mean you can scale this like any other enterprise app. | **Boilerplate**: You end up with many small files (Controller, Service, Model x2, JS) for every DocType. |

---

### 3. Alternative Suggestion: The "Trait/Mixin" or Annotation Approach

Since you asked for suggestions, here is a more modern way to handle the "Private" part without having two physical files:

**The Annotation Processor (Lombok-style)**
Instead of a `_Vehicle` class, you define the fields in the **JSON Metadata** and use a custom annotation processor.

* **How it works:** You only ever see one file: `Vehicle.java`.
* **The Magic:** At compile time, the Baobab Engine injects the fields and methods directly into the bytecode based on the JSON metadata.
* **Why?**: It keeps the project structure incredibly clean. You only have one `Vehicle.java` file where you write your logic, and the "fields" just appear there magically via the IDE plugin.

> **My Recommendation:** Stick to your **`_Vehicle` / `Vehicle**` approach for now. It is more "transparent" for a team starting out. It’s easier to debug "What is this field?" when you can actually open the file and see it.
