Perfect — let’s map out a **full custom app lifecycle** in Baobab, showing exactly **how a `loan_app` wires into the core**, how **code generation**, **hooks execution**, and **BaobabLocal** interact.

We’ll go step by step.

---

# 🗂 1. `loan_app` Folder Structure

```
baobab_apps/
 └── loan_app/
      ├── controllers/
      │     └── LoanController.java  # Optional hook overrides
      ├── hooks.json                  # App-level hook definitions
      ├── metadata/                   # Optional pre-seeded Doctypes
      │     └── Loan.json
      ├── reports/                    # Optional reports
      └── views/                      # Optional view overrides
```

* **Dynamic Doctypes**: stored in `baobab_doctype` table, generated from metadata or JSON in `metadata/Loan.json`.
* **Controller**: optional. Overrides hooks like `beforeSave`, `afterSave`.
* **Hooks.json**: optional global hooks (e.g., on app install, custom events).

---

# 🗂 2. App Registration in Baobab Core

When Baobab starts or an app is installed:

```java
public class AppRegistry {

    private final HookRegistry hookRegistry;

    public AppRegistry(HookRegistry hookRegistry) {
        this.hookRegistry = hookRegistry;
    }

    public void registerApp(String appName, Path appPath) {
        // 1. Load metadata -> create Doctypes dynamically
        Files.list(appPath.resolve("metadata"))
             .filter(p -> p.toString().endsWith(".json"))
             .forEach(jsonFile -> {
                 DoctypeEntity dt = doctypeService.createFromJson(jsonFile);
                 System.out.println("Registered Doctype: " + dt.getName());
             });

        // 2. Scan controllers folder -> auto-register controllers
        Files.list(appPath.resolve("controllers"))
             .filter(p -> p.toString().endsWith(".java"))
             .forEach(ctrlFile -> {
                 Class<?> ctrlClass = compileAndLoad(ctrlFile); // dynamic class load or via Spring
                 hookRegistry.registerController(ctrlClass);    // maps Doctype -> controller
             });

        // 3. Load global hooks (from hooks.json)
        hookRegistry.registerAppHooks(appName, appPath.resolve("hooks.json"));
    }
}
```

✅ Notes:

* Metadata JSON → stored in `baobab_doctype` table.
* Controllers → loaded and registered in `HookRegistry`.
* Optional hooks → executed at defined app events.

---

# 🗂 3. Dynamic Code Generation (Optional)

If a dev creates a Doctype via UI:

1. **Baobab generates a skeleton** (for power devs):

```
loan_app/
 └── controllers/
      └── LoanController.java
```

```java
// Skeleton generated automatically (optional)
public class LoanController extends BaobabDocController<BaobabDocument> {
    @Override
    public Class<BaobabDocument> getDocClass() { return BaobabDocument.class; }
}
```

* This class is **empty**, hooks can be overridden by devs.
* Core **dynamic field handling still works**, no getters/setters required.
* Developer can add **custom methods, validation, or remote methods**.

---

# 🗂 4. Lifecycle of a Loan Document Save

1. **UI submits data**:

```json
{
  "doctype": "Loan",
  "fields": {
    "customer": "John Doe",
    "amount": 5000,
    "status": "Pending"
  }
}
```

2. **Spring controller** receives request:

```java
@PostMapping("/api/doc/save")
public BaobabDocument save(@RequestBody Map<String,Object> payload) {
    BaobabLocal local = BaobabLocal.get();
    local.setCurrentUser(authenticatedUser);
    local.setAppName("loan_app");

    BaobabDocument doc = new BaobabDocument();
    doc.setDoctype((String) payload.get("doctype"));
    doc.setFields((Map<String,Object>) payload.get("fields"));
    local.setCurrentDocument(doc);

    return documentService.save(doc); // executes hooks if controller exists
}
```

3. **DocumentService.save(doc)**:

```java
BaobabDocController controller = hookRegistry.getController(doc.getDoctype());
if(controller != null) {
    controller.beforeSave(doc, local);   // hook execution
}

repository.save(doc);                     // save dynamic JSON fields

if(controller != null) {
    controller.afterSave(doc, local);    // hook execution
}
```

4. **Hooks have full access to BaobabLocal**:

```java
public void beforeSave(BaobabDocument doc, BaobabLocal local) {
    BaobabUser user = local.getCurrentUser();
    // Example: set createdBy
    doc.setCreatedBy(user.getEmail());
}
```

---

# 🗂 5. Key Points

| Concept         | Implementation in Loan App                           |
| --------------- | ---------------------------------------------------- |
| Dynamic Doctype | Stored in DB JSON (`fieldsJson`) + layout            |
| Hooks           | Optional, overridden in `LoanController`             |
| Code generation | Skeleton controller generated for convenience        |
| BaobabLocal     | Holds current user, document, appName, extra context |
| UI              | Reads metadata → renders dynamic fields → posts JSON |
| Repository      | Saves dynamic `fields` JSON to `baobab_document`     |

---

# 🗂 6. Developer Customization Capabilities

1. **Override hooks**: `beforeSave`, `afterSave`, `onLoad`, `onSubmit`.
2. **Custom server methods**: add whitelisted methods in controller.
3. **Custom views / reports**: put in `views/` or `reports/`.
4. **Global app hooks**: in `hooks.json` (e.g., on app install, cron jobs).

✅ This preserves **developer power** while keeping **dynamic foundation**.

---

If you want, I can **draw a full visual flow diagram for `loan_app`**, showing **UI → BaobabLocal → HookRegistry → Controller → Repository → DB → Back to UI**, with dynamic fields and hooks highlighted.

Do you want me to do that next?
