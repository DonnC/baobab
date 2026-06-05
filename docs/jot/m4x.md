Ah! Got it — now we’re talking **truly dynamic documents**, like Frappe. Let’s clarify the approach and fix the earlier issues:

---

# ✅ Key Principles for Dynamic Baobab Documents

1. **No fixed fields in POJO**

   * The `BaobabDocument` **always uses a `Map<String, Object> fields`**.
   * No generated getters/setters. Lombok handles `@Data` for convenience.
   * Typed helpers are optional — can be added by power devs, but **not generated** automatically.

2. **Hooks live only in the Controller**

   * `BaobabDocument` should **not have any hook methods** (`beforeSave`, `afterSave`) at all.
   * Hook lifecycle (`beforeSave`, `afterSave`, `onLoad`, etc.) is **entirely in the controller**.
   * If a dev creates a controller, they can override hooks; if no controller exists, default behavior is just raw save.

3. **Dynamic syncing of fields with metadata**

   * All fields are **stored in JSON** in `baobab_document.data` (Postgres JSONB).
   * When a dev **edits fields in the UI**, the metadata (`baobab_doctype.fieldsJson`) is updated.
   * Document instances automatically **respect the current metadata**: only defined fields are saved, extra fields can be ignored or stored if `allowExtraFields=true`.
   * No static POJO regeneration is required; everything works dynamically.

---

# 🗂 Corrected Document + Controller Flow

### 1. **BaobabDocument**

```java
// src/main/java/com/baobab/core/document/BaobabDocument.java
package com.baobab.core.document;

import lombok.*;
import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.Map;

@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class BaobabDocument {

    private String id;
    private String doctype;
    private Map<String, Object> fields = new HashMap<>();

    private LocalDateTime createdAt;
    private LocalDateTime modifiedAt;
    private String createdBy;
    private String modifiedBy;

    // Escape hatch for power devs
    public Map<String, Object> raw() { return fields; }
}
```

✅ Notes:

* **No hooks here**
* **Fields are fully dynamic**
* `raw()` gives direct access

---

### 2. **BaobabDocController**

```java
// src/main/java/com/baobab/core/controller/BaobabDocController.java
package com.baobab.core.controller;

import com.baobab.core.document.BaobabDocument;
import com.baobab.core.hooks.HookContext;
import com.baobab.core.repository.BaobabRepository;

public abstract class BaobabDocController<T extends BaobabDocument> {

    protected final BaobabRepository<T> repository;

    public BaobabDocController(BaobabRepository<T> repository) {
        this.repository = repository;
    }

    // Optional hooks - dev can override them
    public void beforeSave(T doc, HookContext ctx) {}
    public void afterSave(T doc, HookContext ctx) {}
    public void beforeSubmit(T doc, HookContext ctx) {}
    public void afterSubmit(T doc, HookContext ctx) {}
    public void onLoad(T doc, HookContext ctx) {}

    public T save(T doc, HookContext ctx) {
        beforeSave(doc, ctx);
        repository.save(doc); // dynamic fields always saved
        afterSave(doc, ctx);
        return doc;
    }

    public abstract Class<T> getDocClass();
}
```

✅ Notes:

* Hooks exist **only here**
* Dev can override selectively
* Save/load automatically respects dynamic fields

---

### 3. **Dynamic Field Sync Flow**

**Scenario:** dev updates a Doctype via UI

1. **Update metadata**: `baobab_doctype.fieldsJson` is updated with new fields.
2. **Existing documents**:

   * Fields not in metadata → ignored or stored if `allowExtraFields=true`.
   * Fields in metadata → mapped dynamically into `BaobabDocument.fields`.
3. **UI**:

   * Dynamic form builder reads metadata → builds fields.
   * DocumentService maps form submission into `fields` map → saved in JSONB.
4. **Controller hooks**:

   * Always operate on `fields` map. No static getters needed.
5. **Adding/removing fields**:

   * No code regeneration necessary.
   * Frontend & backend dynamically respect new field structure.

---

### 4. **Benefits of this Approach**

| Feature                  | How Baobab Implements                                        |
| ------------------------ | ------------------------------------------------------------ |
| Fully dynamic fields     | `Map<String,Object>` in document + JSONB storage             |
| Hooks only if overridden | `BaobabDocController` optional override                      |
| UI sync                  | Form builder reads `fieldsJson` metadata                     |
| Power dev escape         | `raw()` for field map + `rawSave()` for bypassing controller |
| No code regeneration     | Dynamic metadata-driven design                               |

---

💡 **Summary:**

* **Document = fully dynamic JSON-backed POJO**
* **Controller = optional hooks + validation**
* **UI + DB = always in sync with metadata**
* **No static code generation for fields** → easier maintenance

---

If you want, I can now **draw the full lifecycle of a dynamic Doctype in Baobab**, showing **UI → metadata → document → controller hooks → DB → back to UI**.

Do you want me to do that next?
