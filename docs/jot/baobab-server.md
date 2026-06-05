The **Baobab-Server** is the "Heart" of the monolith. It is the only executable artifact in your system. Think of it as the **Container** that hosts the Core Engine and dynamically loads the Modules (Apps) you develop.

To achieve a "seamless experience," the server must handle the heavy lifting: classpath scanning, auto-migration, and hot-reloading.

---

## 1. The Baobab-Server Architecture

The server is a standard Spring Boot application, but it acts as a **Platform**. It doesn't contain business logic; it contains the **Loader**.

### How it works:

1. **Scanning:** On startup, it scans for `baobab.app.json` files in the classpath to identify which modules are present.
2. **Metadata Loading:** It reads the JSON definitions for DocTypes from all modules.
3. **Schema Sync:** It compares the current PostgreSQL state with the metadata and runs `ALTER TABLE` commands.
4. **Wiring:** It registers the `VehicleService`, `AccountService`, etc., into the Spring Context.

---

## 2. Seamless Development Workflow (IntelliJ)

For the developer, the experience is automated. We use **Spring DevTools** and a **File Watcher** in the Core.

### A. Creating a New Module

When the dev clicks "New App" in the UI:

1. The Server creates a new folder in the project root (e.g., `/modules/fleet`).
2. It generates a `pom.xml` for that module.
3. It adds that module as a dependency to the main `baobab-server/pom.xml`.
4. **IntelliJ Action:** The dev simply sees a new module pop up in their project tree.

### B. Hot-Reloading Logic

If the dev edits `VehicleService.java` in IntelliJ:

* Spring DevTools detects the change.
* It restarts the Application Context (usually < 2 seconds in a monolith).
* The updated logic is immediately live on the UI.

---

## 3. Production: Adding/Removing Apps

In production, you don't want to mess with source code. You want to drop a "Plugin."

1. **Uploading an App:** The admin uploads a `.jar` file via the Baobab Desk.
2. **Dynamic Loading:** The Baobab-Server moves the JAR to a `/plugins` directory and uses a `ChildFirstClassLoader` to load the new classes without stopping the main process.
3. **Migration:** The Server detects the new Metadata inside the JAR and updates the production database automatically.

---

## 4. The "Baobab Console" (Custom Commands)

Just like Frappe has `bench`, Baobab-Server includes a Command-Line Interface (CLI) or a Web-Console for maintenance.

**Example Commands:**

* `baobab migrate`: Forces a database schema check.
* `baobab clear-cache`: Flushes Redis/Metadata cache.
* `baobab install-app [app_name]`: Downloads and configures a module from a repository.

---

## 5. Core Baobab-Server Schemas (Internal)

To manage this "App" lifecycle, the server needs these tables:

| Table | Purpose |
| --- | --- |
| `baobab_installed_apps` | Registry of active modules and their current versions. |
| `baobab_migrations` | Audit log of every `ALTER TABLE` ever ran by the server. |
| `baobab_jobs` | Queue for background tasks (Emailing, Batch Processing). |

---

## 6. Background & Notification Engine

The Server runs a "Worker Thread Pool" by default.

* **Notifications:** You define a template in the UI. The Server has a `NotificationManager` that uses `JavaMailSender`.
* **Batch Jobs:** If you need to calculate monthly interest for 1 million accounts, you create a `BatchJob` class. The Server splits this into "Pages" (e.g., 1000 records at a time) to prevent memory crashes.

```java
// Logic inside Baobab-Server Core
@Scheduled(fixedDelay = 5000)
public void runBackgroundQueue() {
    Job job = db.query("SELECT * FROM baobab_jobs WHERE status = 'Pending' LIMIT 1");
    if (job != null) {
        // Execute the class defined in job.handler_class
    }
}

```

---

## Summary of the Orchestration

1. **Developer:** Stays in the UI for 80% of tasks (Fields, Layouts, Basic Hooks).
2. **IntelliJ:** Used only for 20% (Complex math, custom algorithms, third-party integrations).
3. **Baobab-Server:** The "Glue" that makes sure the UI changes turn into Java code and the Java code finds the Database.

### The Next Practical Step

I can provide the **`BaobabAppLoader`** class. This is the code that runs on startup to find all your modules and register their `DocTypes`. This is what makes the server "aware" of your Fleet and Accounts apps.

---

To make **Baobab-Server** a truly seamless "Platform," we need to configure the project so that Maven (the build tool) and Spring (the runtime) work together to treat your apps as pluggable modules.

Here is the technical blueprint for the **Baobab-Server** core, including the Maven orchestration and the Startup Loader.

---

## 1. The Maven "Orchestrator" (Parent POM)

The root `pom.xml` ensures that when you build the project, every app (Fleet, Accounts) is packaged and provided to the Server.

```xml
<modules>
    <module>baobab-core</module>
    <module>baobab-server</module>
    <module>modules/fleet-management</module>
    <module>modules/accounts</module>
</modules>

<dependencies>
    <dependency>
        <groupId>com.baobab</groupId>
        <artifactId>baobab-core</artifactId>
        <version>${project.version}</version>
    </dependency>
</dependencies>

```

---

## 2. The `BaobabAppLoader` (The Startup Engine)

This class runs the moment the server starts. It scans the classpath for a file named `baobab-app.json` inside any JAR. This is how the server "discovers" that the Fleet module is present.

```java
@Component
@Slf4j
public class BaobabAppLoader implements CommandLineRunner {

    @Autowired
    private BaobabSchemaManager schemaManager;
    
    @Autowired
    private BaobabDocRegistry docRegistry;

    @Override
    public void run(String... args) throws Exception {
        log.info("Baobab Server starting discovery...");

        // 1. Scan for all "baobab-app.json" files in the classpath
        ResourcePatternResolver resolver = new PathMatchingResourcePatternResolver();
        Resource[] resources = resolver.getResources("classpath*:baobab-app.json");

        for (Resource resource : resources) {
            AppMetadata app = parseAppJson(resource);
            log.info("Found Module: {}", app.getAppName());
            
            // 2. Register DocTypes found in this module
            loadModuleDocTypes(app);
        }

        // 3. Run Auto-Migration (Compare Metadata to Database)
        schemaManager.syncAll();
        
        log.info("Baobab System Ready.");
    }
}

```

---

## 3. The Auto-Migration Engine (`SchemaMigrator`)

The developer should **never** write SQL `CREATE TABLE` or `ALTER TABLE`. The engine handles it by comparing the `_Vehicle.java` fields with the actual DB columns.

```java
@Service
public class BaobabSchemaManager {

    @Autowired
    private JdbcTemplate jdbcTemplate;

    public void syncAll() {
        // Get all registered DocTypes
        for (DocType doc : registry.getAll()) {
            String tableName = "tab" + doc.getName();
            
            if (!tableExists(tableName)) {
                createTable(doc);
            } else {
                updateColumns(doc);
            }
        }
    }

    private void updateColumns(DocType doc) {
        // Logic: Fetch existing columns from Postgres 'information_schema'
        // Compare with DocType fields. If missing, run ALTER TABLE.
        // If field type changed (e.g., Int to String), log a warning or migrate.
    }
}

```

---

## 4. Seamless Dev Flow: The File Watcher

For the "IntelliJ-only-for-custom-code" experience, the `baobab-core` includes a **SourceGenerator**.

1. **UI Change:** User adds a "Color" field to `Vehicle` in the browser.
2. **Server Action:** The `BaobabGeneratorService` identifies the physical file path of `_Vehicle.java` in the dev's local filesystem and rewrites it.
3. **Spring DevTools:** It notices the `.java` file changed, triggers a recompile, and restarts the context.
4. **Result:** The developer sees the new field in their IDE and the UI immediately.

---

## 5. Deployment: The `baobab-server.jar`

In production, you don't have source code. You have a "Fat JAR."

* **Structure:** The `baobab-server.jar` contains the `baobab-core` and all the `module-*.jar` files inside its `/lib` folder.
* **Startup:** You run `java -jar baobab-server.jar`.
* **Tenant Management:** The server reads the `baobab_tenants` table to know which domain maps to which database schema or ID.

---

## 6. Default Services (Notifications & Jobs)

The `baobab-server` provides these out of the box:

* **Emailing:** Just call `baobab.getMailService().send(to, subject, body)`. It uses the `system_settings` for SMTP.
* **Background Workers:**
```java
// In any module
baobab.getJobScheduler().enqueue(() -> {
    // This logic runs in a background thread
    // The server tracks it in 'baobab_jobs' table
});

```



---

## 7. The Final Database Schemas (The Registry)

Here are the DDLs to get the "Brain" of the server started:

```sql
-- Tracks every app installed in the monolith
CREATE TABLE baobab_app (
    app_id VARCHAR(50) PRIMARY KEY,
    app_name VARCHAR(100),
    base_package VARCHAR(255),
    is_active BOOLEAN DEFAULT TRUE
);

-- Tracks the ID sequences for every DocType
--- may need to keep record of which Document has this serie applied to to avoid collision with other document's series
CREATE TABLE baobab_series (
    name VARCHAR(100) PRIMARY KEY, -- e.g., 'VHL-2026-'
    current INT NOT NULL DEFAULT 0
);

-- Tracks background job execution
CREATE TABLE baobab_jobs (
    id UUID PRIMARY KEY,
    handler_class VARCHAR(255),
    payload JSONB,
    status VARCHAR(20), -- 'Pending', 'Running', 'Completed', 'Failed'
    scheduled_at TIMESTAMP
);

```

### The Path Forward

Your team now has the logic for:

1. **Orchestration** (`BaseService` & `BaseController`)
2. **Inter-app Logic** (`HookManager`)
3. **Automation** (`SchemaManager` & `NamingService`)
4. **Platform Loading** (`BaobabAppLoader`)

**What would you like to see next?** I can help with the **Frontend JS Framework** (how the Desk renders these forms) or the **Security Filter** for API Key management.