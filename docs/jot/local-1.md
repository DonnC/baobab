Exactly — now we can refine the architecture to make **BaobabLocal fully global per request**, and put the **sync logic in the base class**, so developers don’t have to manually call it every time. Let’s integrate this cleanly.

---

# 🗂 1. Base Document Class With Auto Sync

We put the **field sync methods** in `BaobabDocument` itself and let the framework automatically call them **before saving** and **after loading**. Devs can override them if needed.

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

    /** 
     * Auto-sync from dynamic fields into typed fields.
     * Called automatically by framework before controller hooks.
     */
    public void syncFieldsFromDocument() {
        // default does nothing; dev can override in generated POJO
    }

    /** 
     * Auto-sync typed fields into dynamic fields map.
     * Called automatically by framework after controller hooks.
     */
    public void syncDocumentFields() {
        // default does nothing; dev can override in generated POJO
    }
}
```

---

# 🗂 2. BaobabLocal: Fully Global, Per-Request, Auto-Initialized

We remove the need to **pass it everywhere**. Any service, controller, or hook can access it via `BaobabLocal.get()`.

```java
// src/main/java/com/baobab/core/hooks/BaobabLocal.java
package com.baobab.core.hooks;

import com.baobab.core.document.BaobabDocument;
import com.baobab.core.user.BaobabUser;
import lombok.Getter;
import lombok.Setter;

import java.util.HashMap;
import java.util.Map;

public class BaobabLocal {

    private static final ThreadLocal<BaobabLocal> local = ThreadLocal.withInitial(BaobabLocal::new);

    @Getter @Setter private BaobabUser currentUser;
    @Getter @Setter private BaobabDocument currentDocument;
    @Getter @Setter private String appName;
    @Getter private final Map<String, Object> contextData = new HashMap<>();

    public static BaobabLocal get() { return local.get(); }
    public static void set(BaobabLocal value) { local.set(value); }
    public static void clear() { local.remove(); }

    public void put(String key, Object value) { contextData.put(key, value); }
    public Object get(String key) { return contextData.get(key); }
}
```

---

# 🗂 3. Auto-Initialize BaobabLocal for Each Request

We can use a **Spring filter or interceptor** so that every request automatically creates and populates `BaobabLocal`:

```java
// src/main/java/com/baobab/core/hooks/BaobabLocalFilter.java
package com.baobab.core.hooks;

import com.baobab.core.user.BaobabUser;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletRequest;
import jakarta.servlet.ServletResponse;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.filter.GenericFilterBean;

public class BaobabLocalFilter extends GenericFilterBean {

    @Override
    public void doFilter(ServletRequest request, ServletResponse response, FilterChain chain) 
            throws java.io.IOException, jakarta.servlet.ServletException {

        try {
            BaobabLocal local = BaobabLocal.get();

            // 1. Retrieve user from custom auth API
            BaobabUser user = getUserFromRequest((HttpServletRequest) request);
            local.setCurrentUser(user);

            // 2. Set app name or other defaults
            local.setAppName("default"); // can be overridden by request param

            // 3. Optionally populate other defaults / arbitrary context
            local.put("request", request);

            // Proceed with request
            chain.doFilter(request, response);
        } finally {
            BaobabLocal.clear(); // prevent memory leaks
        }
    }

    private BaobabUser getUserFromRequest(HttpServletRequest request) {
        // call your custom auth service here
        return new BaobabUser(request.getHeader("X-User-Email"));
    }
}
```

✅ Advantages:

* **BaobabLocal is available globally** via `BaobabLocal.get()` anywhere in the framework.
* **Hooks, services, controllers** don’t need `HookContext` passed in manually.
* Developers can **put arbitrary key/value** in `contextData` to share across hooks or tasks.

---

# 🗂 4. Framework Flow With Auto Sync

1. **Request received → BaobabLocal initialized**

   * `currentUser` populated
   * Default context data set

2. **Controller Service**:

```java
BaobabDocument doc = new Loan(); // generated POJO
doc.setDoctype("Loan");
doc.setFields(payload);

// 1. Sync JSON -> typed fields
doc.syncFieldsFromDocument();

// 2. Execute beforeSave hook
loanController.beforeSave(doc); // no BaobabLocal param needed
// hooks can access BaobabLocal.get()

// 3. Sync typed fields back -> JSON
doc.syncDocumentFields();

// 4. Save to repository (dynamic JSON fields)
repository.save(doc);

// 5. Execute afterSave hook
loanController.afterSave(doc);
```

---

# 🗂 5. Developer Advantages

| Feature                        | Benefit                                                                                      |
| ------------------------------ | -------------------------------------------------------------------------------------------- |
| Auto-sync in base class        | Dev only overrides if needed; framework handles JSON ↔ typed fields                          |
| BaobabLocal globally available | Hooks & services can access `currentUser`, `currentDocument`, appName, or any custom context |
| Auto-initialize per request    | No explicit wiring; every request starts with a clean context                                |
| Arbitrary context data         | Devs can store extra values for later access in any part of framework                        |

---

💡 **Summary**

* `BaobabDocument` now has **sync methods in base class**, automatically called by framework.
* `BaobabLocal` is **global, thread-local, per-request**, initialized at the very start.
* Controllers and hooks **never need explicit context injection**, but still have full access.
* Developers can **override sync methods** for typed POJOs.

---

If you want, I can **show the full request lifecycle for the Loan example now**, including:

1. **BaobabLocal initialization**
2. **Dynamic POJO syncing**
3. **Hook execution**
4. **Repository save**
5. **Response back to UI**

This will be a complete blueprint of **how a single Loan save request flows through Baobab**.

Do you want me to do that next?
