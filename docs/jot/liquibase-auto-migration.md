Since you are used to **Liquibase**, we can leverage its power while making it "invisible" to the developer. In Baobab, we don't write XML or YAML changelogs by hand. Instead, the **Baobab-Server** acts as a Liquibase wrapper.

Here is how we manage migrations, the physical column updates, and the "Safety Net" of the `additionalData` column.

---

## 1. The Migration Strategy: "Diff & Push"

In a standard Spring app, you write a Liquibase script, then update your Java code. In **Baobab**, we reverse it:

1. **UI Save:** You add a field `color` to the `Vehicle` DocType.
2. **Model Update:** The server rewrites the `_Vehicle.java` class.
3. **Liquibase Generation:** The server compares the new `_Vehicle.java` (using reflection) against the current DB schema.
4. **Auto-Execution:** The server generates a temporary Liquibase `ChangeSet` and executes it immediately via the Liquibase API.

### Why Liquibase API?

Instead of static files, we use the `liquibase.database.Database` and `liquibase.diff` packages. This allows the server to programmatically say: *"I see a new field in Java that isn't in Postgres. Generate the 'ADD COLUMN' SQL and run it now."*

---

## 2. Handling "Breaking" Changes

You mentioned field alterations or deletions. Here is the framework's "Safety First" policy:

* **Renaming:** If you rename a field in the UI, the engine creates a Liquibase `renameColumn` change.
* **Type Change:** If you change an `Int` to a `String`, the engine checks if the column is empty. If it has data, the migration **pauses** and sends a notification to the UI: *"Manual data migration required for column 'odometer'."*
* **Deletion:** We **never** drop columns. If a field is deleted in the UI, the engine marks it as `hidden` in the metadata. The column remains in the DB as a "ghost" column so no data is lost.

---

## 3. The `additionalData` "Safety Net"

Every `BaseBResource` contains a `jsonb` column. This is your "Extensibility Escape Hatch."

### A. Database Definition

```sql
ALTER TABLE tabVehicle ADD COLUMN additional_data JSONB DEFAULT '{}';

```

### B. Java Mapping (The Hybrid Model)

The `_Vehicle` class handles the hard-coded columns, while the `BaseBResource` handles the dynamic ones.

```java
@Data
public abstract class BaseBResource {
    // Standard Columns
    private String name;
    private UUID tenantId;

    // The Safety Net
    @JdbcTypeCode(SqlTypes.JSON)
    private Map<String, Object> additionalData = new HashMap<>();

    // Helper methods for the dev
    public void setCustomValue(String key, Object value) {
        this.additionalData.put(key, value);
    }
}

```

### When is `additionalData` used?

1. **UI Custom Fields:** If a user adds a field via the UI and clicks "Save without Restart," the data is temporarily stored in `additionalData` until the next server compile.
2. **Integrations:** If an external API sends 50 fields but you only care about 5, the other 45 are stored in `additionalData` so they are not lost.
3. **Rapid Prototyping:** If you want to store something without triggering a DB migration.

---

## 4. How it looks in a Monolith App (Fleet Example)

Let's assume a record is created.

**The Record in Postgres (`tabVehicle`):**

| name | license_plate | fuel_type | additional_data |
| --- | --- | --- | --- |
| VHL-001 | B-123-XY | Hybrid | `{"gps_provider": "Garmin", "last_inspected_by": "John"}` |

**The Logic in Java:**

```java
Vehicle v = vehicleService.get("VHL-001");

// Accessing physical columns (Type-Safe)
String plate = v.getLicensePlate(); 

// Accessing the Safety Net (Dynamic)
String gps = (String) v.getAdditionalData().get("gps_provider"); 

```

---

## 5. Summary of the Developer Experience

1. **Dev** makes a change in the UI.
2. **Baobab-Server** uses **Liquibase Hibernate Extension** logic to detect the difference.
3. **Baobab-Server** executes the DDL.
4. **Dev** opens IntelliJ; the `_Vehicle.java` is already updated with the new column.
5. **Dev** uses `additionalData` for any "messy" or highly dynamic data that doesn't deserve a column yet.

---

Integrating Liquibase programmatically is the "Enterprise way" to handle your vision. It allows the **Baobab-Server** to be the authority on the schema without forcing the developer to manually write migration scripts for every UI change.

Here is how we orchestrate the "Invisible Liquibase" and the convenience methods for your `additionalData` JSONB field.

---

## 1. Programmatic Liquibase: The "Schema Sync" logic

Instead of waiting for a restart, the **Baobab-Server** can trigger a migration at runtime when a DocType is saved in the UI. We use the Liquibase `Diff` API to compare your newly generated Java Entity against the live Database.

### The Auto-Migrator Service

```java
@Service
public class BaobabMigrationService {

    @Autowired
    private DataSource dataSource;

    public void syncDocTypeToDb(Class<?> entityClass) throws Exception {
        // 1. Create a Liquibase Database connection
        Database db = DatabaseFactory.getInstance()
            .findCorrectDatabaseImplementation(new JdbcConnection(dataSource.getConnection()));

        // 2. Perform a Diff between Hibernate Metadata and the Actual DB
        // This identifies new columns, changed types, etc.
        CommandLineUtils.doDiff(db, getHibernateDatabaseReference(), null);
        
        // 3. Generate and Execute the ChangeSet
        // Baobab handles the "ADD COLUMN" or "CREATE TABLE" SQL automatically
        log.info("Migration successful for {}", entityClass.getSimpleName());
    }
}

```

---

## 2. Advanced `additionalData` with Convenience Methods

To avoid the clunky `v.getAdditionalData().get("key")` syntax, we add "Fluent Accessors" to the `BaseBResource`. This makes the code readable and "Frappe-like."

### The Base Resource Implementation

```java
@Data
public abstract class BaseBResource {
    
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "additional_data", columnDefinition = "jsonb")
    private Map<String, Object> additionalData = new HashMap<>();

    /**
     * Convenience: Get a value or return default
     */
    @SuppressWarnings("unchecked")
    public <T> T get(String key, T defaultValue) {
        return (T) additionalData.getOrDefault(key, defaultValue);
    }

    /**
     * Convenience: Fluent setter
     * Usage: doc.set("color", "Red").set("is_priority", true);
     */
    public BaseBResource set(String key, Object value) {
        if (this.additionalData == null) this.additionalData = new HashMap<>();
        this.additionalData.put(key, value);
        return this;
    }

    /**
     * Type-safe Fetching
     */
    public String getString(String key) { return get(key, null); }
    public Integer getInt(String key) { return get(key, 0); }
    public Boolean getBool(String key) { return get(key, false); }
}

```

### Usage in Business Logic

Now your `VehicleService` looks incredibly clean:

```java
public void beforeCreate(Vehicle v) {
    // No more Map casting!
    String gps = v.getString("gps_id");
    
    if (v.getBool("is_emergency")) {
        v.set("priority_level", "High");
    }
}

```

---

## 3. Handling the "Liquibase Safety" for Custom Logic

When a developer adds a column in the UI, Baobab creates a **Versioned Changelog** file on the disk (e.g., `db/changelog/fleet/20260115_add_color_to_vehicle.xml`).

1. **Transparency:** The dev can see exactly what SQL was run in the `DATABASECHANGELOG` table.
2. **Liquibase Integrity:** Because we use actual Liquibase files, if you move to a new server, a simple `mvn liquibase:update` will rebuild the entire database from scratch perfectly.
3. **Conflict Prevention:** If two devs change the same DocType, Liquibase’s MD5 checksums will flag the conflict before the code is merged.

---

## 4. Summary of the "Seamless" Architecture

| Feature | How Baobab Handles It |
| --- | --- |
| **New Column** | UI Change → `_Vehicle.java` update → Liquibase Diff → `ALTER TABLE` executed. |
| **Extra Data** | Store in `additionalData` via `v.set("key", value)`. No migration needed. |
| **Type Changes** | Liquibase warns if data exists; otherwise, it executes the change. |
| **Dev Workflow** | Changes are live instantly. IntelliJ only for complex methods. |

---

### High-Value Next Step

Would you like to see how the **Baobab Desk (UI)** sends these metadata changes to the server? I can show the JSON payload and how the `BaobabGeneratorService` handles the file-writing logic.

[Intro to Liquibase and Spring Boot](https://www.youtube.com/watch?v=AOe5eKwKMI8)
This video provides a practical look at how Liquibase integrates into Spring Boot projects to manage database versioning, which is the foundation of the automated migration system we are building.

---

To implement this, we need to bridge the gap between a **JSON payload from the browser** and **physical Java code + Liquibase XML** on the server. This is the most critical part of the Baobab "seamless" experience.

---

## 1. The Desk UI Payload

When a user clicks "Save" in the DocType editor, the JS frontend sends a structured JSON. This isn't just a list of fields; it includes the **Module** info so the server knows where to write the files.

**`POST /api/core/doctype/save`**

```json
{
  "name": "Vehicle",
  "module": "fleet",
  "base_package": "com.baobab.fleet",
  "naming_rule": "VHL-.YYYY.-.#####",
  "fields": [
    {"fieldname": "license_plate", "fieldtype": "Data", "unique": true},
    {"fieldname": "fuel_type", "fieldtype": "Select", "options": "Petrol\nDiesel\nHybrid"}
  ]
}

```

---

## 2. The Generator Service (Writing the Code)

The `BaobabGeneratorService` is responsible for two things:

1. **Code Scaffolding:** Writing the `_Vehicle.java` and (if it doesn't exist) the `Vehicle.java`.
2. **Liquibase Generation:** Creating a physical `.xml` changelog file in the module's resource folder.

```java
@Service
public class BaobabGeneratorService {

    @Value("${baobab.modules.path}") // e.g., "./modules"
    private String modulesRoot;

    public void generate(DocTypeMetadata meta) throws IOException {
        String modulePath = modulesRoot + "/" + meta.getModule();
        
        // 1. Generate _Vehicle.java (The Overwritable Private Class)
        String privateClassSource = generatePrivateSource(meta);
        writeSourceFile(modulePath, meta.getBasePackage() + ".model", "_" + meta.getName(), privateClassSource);

        // 2. Generate Vehicle.java (The Extension Class - only if missing)
        if (!sourceFileExists(modulePath, meta.getBasePackage() + ".model", meta.getName())) {
            String publicClassSource = generatePublicSource(meta);
            writeSourceFile(modulePath, meta.getBasePackage() + ".model", meta.getName(), publicClassSource);
        }

        // 3. Generate Liquibase Changelog
        generateLiquibaseChangelog(meta, modulePath);
    }

    private void generateLiquibaseChangelog(DocTypeMetadata meta, String modulePath) throws IOException {
        String timestamp = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMddHHmmss"));
        String filename = timestamp + "_sync_" + meta.getName().toLowerCase() + ".xml";
        Path path = Paths.get(modulePath, "src/main/resources/db/changelog/", filename);
        
        // Use a template engine (Mustache/FreeMarker) to create the XML
        String xml = createLiquibaseXml(meta); 
        Files.createDirectories(path.getParent());
        Files.writeString(path, xml);
    }
}

```

---

## 3. The "Part 3" Logic: Programmatic Liquibase Execution

This is how we run the migration **without** restarting the server. We use the Liquibase API to execute the file we just generated.

```java
@Service
public class BaobabMigrationService {

    @Autowired
    private DataSource dataSource;

    public void executeMigration(String changelogPath) {
        try (Connection connection = dataSource.getConnection()) {
            Database database = DatabaseFactory.getInstance()
                .findCorrectDatabaseImplementation(new JdbcConnection(connection));

            // We point Liquibase to the exact file the Generator just created
            Liquibase liquibase = new Liquibase(changelogPath, new FileSystemResourceAccessor(), database);
            
            // Execute! This runs the 'ALTER TABLE' or 'CREATE TABLE'
            liquibase.update(new Contexts(), new LabelExpression());
            
            log.info("Database schema synchronized successfully.");
        } catch (Exception e) {
            throw new RuntimeException("Schema sync failed!", e);
        }
    }
}

```

---

## 4. Why this works for the Developer

1. **On the Desk UI:** The user hits save. The progress bar shows "Generating Code..." then "Syncing Database...".
2. **On the Server:** The `_Vehicle.java` is updated. Liquibase adds the column.
3. **In IntelliJ:** Because the file on disk changed, IntelliJ's "File Watcher" picks up the new `_Vehicle.java`.
4. **At Runtime:** The **Core Controller** can now immediately accept the new field in a JSON POST because the Hibernate mapping and the DB column are already in sync.

---

## 5. Seamless Naming Rules Logic

You asked for the logic of how the core handles the `VHL-.YYYY.-.#####` rule during a save.

```java
@Service
public class NamingService {
    
    public String parseAndGenerate(String rule, String doctype) {
        // Example Rule: VHL-.YYYY.-.#####
        String result = rule;
        
        // Handle Date Components
        if (result.contains(".YYYY.")) {
            result = result.replace(".YYYY.", String.valueOf(LocalDate.now().getYear()));
        }
        
        // Handle Sequence Components
        if (result.contains("#####")) {
            String prefix = result.split("#####")[0];
            long nextId = getNextSequence(prefix); // From baobab_series table
            String formattedId = String.format("%05d", nextId);
            result = result.replace("#####", formattedId);
        }
        
        return result;
    }
}

```

### Next Steps for the Team

1. **Scaffold the Core:** Implement the `BaobabGeneratorService` with a template engine like **Thymeleaf** to generate the Java and XML code.
2. **Configure Spring Boot:** Ensure `spring.devtools.restart.enabled=true` is set so the server reloads the new classes in dev mode.

**Would you like me to provide the Thymeleaf templates for the `_Vehicle.java` and the Liquibase XML?** This will give your generator the "ink" it needs to write the files.