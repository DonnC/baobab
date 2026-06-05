Ditching JSON for hooks in favor of a **Java-centric approach** is a major upgrade. It gives you compile-time safety, IDE autocompletion, and makes the framework feel "Native Spring." We will use a **Custom Annotation** and a **Bean Post Processor** to register these hooks automatically.

---

## 1. Java-Based Hooks (Annotation Style)

Instead of a JSON file, we define a `@BaobabHook` annotation. Any Spring Bean can listen to events from any DocType.

### The Annotation

```java
@Target(ElementType.METHOD)
@Retention(RetentionPolicy.RUNTIME)
public @interface BaobabHook {
    String doctype();     // e.g., "Vehicle"
    HookEvent event();    // enum: BEFORE_INSERT, AFTER_SAVE, etc.
}

```

### Usage in a Module (e.g., Accounts App listening to Fleet App)

```java
@Component
public class FleetAccountingHooks {

    @BaobabHook(doctype = "FuelLog", event = HookEvent.AFTER_SAVE)
    public void createExpenseEntry(FuelLog doc) {
        // Business logic: Create a General Ledger entry when fuel is logged
        log.info("Creating accounting entry for fuel log: {}", doc.getName());
    }
}

```

---

## 2. The Baobab App Lifecycle (Creation to Execution)

Here is the step-by-step process of creating a "Fleet Management" app and extending it.

### Step A: App Creation & Initialization

1. **Command:** You create a folder `modules/fleet-management` with a `baobab-app.json`.
2. **Registration:** The `BaobabAppLoader` detects the module and ensures the package `com.baobab.fleet` is scanned.

### Step B: Defining a DocType

You define "Vehicle" via the Desk UI.

* **Action:** Click "Save" in the UI.
* **Result:** `BaobabGeneratorService` triggers.

### Step C: Generated Files

The system generates the following in your module folder:

1. **`_Vehicle.java` (The Base):** Contains the UUID, Name, and JSONB fields mapped to `tabVehicle`.
2. **`Vehicle.java` (The Extension):** Empty class where you add custom methods.
3. **`VehicleService.java` (The Logic):** Where you handle business rules.

---

## 3. Extending the App: Custom Logic

### Adding a Custom Method to the Class (`Vehicle.java`)

This is where you put logic that belongs to the *data object*.

```java
public class Vehicle extends _Vehicle {
    
    // Custom method to return a formatted display name
    public String getFullIdentity() {
        return String.format("%s [%s]", this.getMake(), this.getLicensePlate());
    }
}

```

### Customizing the Service (`VehicleService.java`)

This is where you put the *orchestration* logic.

```java
@Service("VehicleService")
public class VehicleService extends BaseService<Vehicle> {

    @Override
    public void beforeCreate(Vehicle doc) {
        // Custom validation: Ensure license plate is uppercase
        if (doc.getLicensePlate() != null) {
            doc.setLicensePlate(doc.getLicensePlate().toUpperCase());
        }
    }

    // A brand new custom business method
    public void decommissionVehicle(String name) {
        Vehicle v = getOneByName(name);
        v.setStatus("Retired");
        save(v);
        baobab.msgprint("Vehicle has been successfully decommissioned.");
    }
}

```

---

## 4. Out-of-the-Box REST API (Examples)

Since the `BaobabResourceController` is generic, here is how you interact with your new app immediately.

### 1. Create a New Vehicle

* **Endpoint:** `POST /api/resource/Vehicle`
* **Payload:**

```json
{
  "license_plate": "abc-123",
  "make": "Toyota",
  "model": "Hilux",
  "status": "Active",
  "additional_data": {
    "color": "White",
    "last_service_notes": "All good"
  }
}

```

* **Response:** `201 Created` with `id: "uuid-..."` and `name: "VHL-0001"`.

### 2. Fetch a Document (with Child Tables)

* **Endpoint:** `GET /api/resource/SalesInvoice/INV-001`
* **Response:**

```json
{
  "id": "550e8400-e29b-41d4-a716-446655440000",
  "name": "INV-001",
  "customer": "CUST-99",
  "items": [
    {
      "item_code": "TIRE-01",
      "qty": 4,
      "rate": 150.00,
      "idx": 0
    }
  ],
  "grand_total": 600.00
}

```

### 3. Search for Autocomplete (Links)

* **Endpoint:** `GET /api/resource/Customer/search?query=John`
* **Response:**

```json
[
  { "id": "uuid-1", "name": "CUST-001", "display_name": "John Doe" },
  { "id": "uuid-2", "name": "CUST-042", "display_name": "Johnny Bravo" }
]

```

---

## 5. The Startup Sequence (Putting it all together)

When you hit "Run" in your IDE:

1. **Spring Boot** starts up.
2. **App Loader** scans all JARs/Folders for `baobab-app.json`.
3. **Hook Manager** scans all `@BaobabHook` methods and builds an in-memory execution map.
4. **Migration Service** checks if any new DocTypes were added while the server was off and updates Postgres.
5. **Registry** warms up the cache with core metadata.
6. **Desk UI** is served via the static resources folder.

---

## Milestone Reference Check

| Stage | Mechanism | Result |
| --- | --- | --- |
| **Hooks** | `@BaobabHook` | Type-safe, decoupled Java logic. |
| **Extension** | Inheritance | `Vehicle` extends `_Vehicle` (Safe from generator). |
| **API** | Generic Controller | CRUD and Search work instantly for all apps. |

**Would you like me to provide the "Hook Processor" code?** This is the piece of Java code that finds those annotations and makes sure they actually run when a document is saved.

---

To finalize the **Java-based Hook System**, we need a **BeanPostProcessor**. This component scans all Spring beans as they initialize, identifies methods marked with `@BaobabHook`, and registers them into the `HookManager`.

This ensures that the moment your server starts, the "wiring" between your modules is complete without a single line of XML or JSON.

---

## 1. The Hook Processor (The Wire-Man)

This class acts as the bridge between your custom Java methods and the Baobab core engine.

```java
@Component
@Slf4j
public class BaobabHookProcessor implements BeanPostProcessor {

    @Autowired private HookManager hookManager;

    @Override
    public Object postProcessAfterInitialization(Object bean, String beanName) throws BeansException {
        Method[] methods = bean.getClass().getMethods();
        for (Method method : methods) {
            if (method.isAnnotationPresent(BaobabHook.class)) {
                BaobabHook ann = method.getAnnotation(BaobabHook.class);
                
                // Register the hook: (DocType, Event, BeanInstance, Method)
                hookManager.register(ann.doctype(), ann.event(), bean, method);
                
                log.info("Registered Hook: {} on {} for event {}", 
                    beanName, ann.doctype(), ann.event());
            }
        }
        return bean;
    }
}

```

---

## 2. Updated Hook Manager (The Executioner)

Now that we are using Java methods directly, the `HookManager` stores references to the actual beans in the Spring Context.

```java
@Service
public class HookManager {

    // Map<DocType, Map<Event, List<HookRunner>>>
    private final Map<String, Map<HookEvent, List<HookRunner>>> registry = new ConcurrentHashMap<>();

    public void register(String doctype, HookEvent event, Object bean, Method method) {
        registry.computeIfAbsent(doctype, k -> new ConcurrentHashMap<>())
                .computeIfAbsent(event, k -> new CopyOnWriteArrayList<>())
                .add(new HookRunner(bean, method));
    }

    public void execute(String doctype, HookEvent event, Object doc) {
        Map<HookEvent, List<HookRunner>> events = registry.get(doctype);
        if (events == null) return;

        List<HookRunner> runners = events.get(event);
        if (runners != null) {
            for (HookRunner runner : runners) {
                try {
                    runner.method().invoke(runner.bean(), doc);
                } catch (Exception e) {
                    throw new BaobabHookException("Failed to execute hook for " + doctype, e);
                }
            }
        }
    }

    private record HookRunner(Object bean, Method method) {}
}

```

---

## 3. Full App Lifecycle Example: "The Driver Management App"

Let's walk through the creation of a new module to see the entire Baobab flow in action.

### 1. Create the App

Developer creates `modules/driver-mgmt/baobab-app.json`.

```json
{
  "app_name": "driver_mgmt",
  "base_package": "com.baobab.driver",
  "requires": ["fleet"]
}

```

### 2. Define the DocType

Developer defines a "Driver" DocType via the Desk UI with fields: `full_name` (Data), `license_type` (Select), and `vehicle` (Link to Vehicle).

### 3. File Generation (Auto-Magic)

The `BaobabGeneratorService` creates:

* `_Driver.java`: With UUID, name, and field mappings.
* `Driver.java`: Where the developer adds custom Java methods.
* `DriverService.java`: Standard CRUD logic.

### 4. Custom Business Logic (The Service)

The developer wants to prevent assigning a vehicle if it's currently "In Service."

```java
@Service("DriverService")
public class DriverService extends BaseService<Driver> {

    @Autowired private BaobabDB db;

    @Override
    public void beforeCreate(Driver doc) {
        // Check vehicle status using a custom SQL check
        var vehicle = db.sql("SELECT status FROM tabVehicle WHERE id = ?", doc.getVehicle()).get(0);
        
        if ("In Service".equals(vehicle.get("status"))) {
            throw new RuntimeException("Cannot assign a vehicle that is currently being serviced!");
        }
    }
}

```

### 5. Inter-Module Logic (The Hook)

The **Fleet App** wants to update a vehicle's "Last Driver" field whenever a Driver record is saved.

```java
@Component
public class VehicleUpdateHooks {

    @Autowired private BaobabDB db;

    @BaobabHook(doctype = "Driver", event = HookEvent.AFTER_SAVE)
    public void updateVehicleLastDriver(Driver doc) {
        db.sql("UPDATE tabVehicle SET last_driver = ? WHERE id = ?", 
               doc.getName(), doc.getVehicle());
    }
}

```

---

## 4. REST API Payloads (Standardized)

This is how your frontend (or external systems) talk to the new Driver app.

**Request: Create Driver**
`POST /api/resource/Driver`

```json
{
  "full_name": "Michael Schumacher",
  "license_type": "Class A",
  "vehicle": "8f3e2210-..." 
}

```

**Request: Get Driver List (Multi-Tenant)**
`GET /api/resource/Driver?limit=10`
*The backend automatically appends `WHERE tenant_id = 'your-org-id'`.*

**Request: Global Search**
`GET /api/core/search?query=Schu`

```json
[
  { "doctype": "Driver", "name": "DRV-001", "display_name": "Michael Schumacher" }
]

```

---

## Milestone Achievement Summary

| Milestone | Feature | Delivery |
| --- | --- | --- |
| **1-3** | Core & Registry | **Done.** Redis/Caffeine abstracted metadata. |
| **4-6** | Persistence | **Done.** UUID + Name, Naming series, and Smart SQL. |
| **7-8** | Generation | **Done.** FreeMarker based `_Class` and `Class` split. |
| **12** | Hooks | **Done.** Java Annotation based registration system. |
| **10** | API | **Done.** Generic REST Controller for all DocTypes. |

**What is the final piece of the puzzle you'd like to see?** I recommend the **Deployment & Packaging** strategy: How to bundle all these modules and the React "Desk" into a single, production-ready JAR file. Would you like to see that?