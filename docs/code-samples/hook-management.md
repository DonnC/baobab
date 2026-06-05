Perfect 👌 thanks for the correction — since your `hooks.json` is **document-centric** (i.e. devs always hook into a specific `Document` type, and then into lifecycle events of that document), let’s revise the **HookRegistry** and **HookManager** to match that format.

---

## 🔹 HookRegistry

```java
package com.baobab.core.hooks;

import java.util.*;

/**
 * Holds mapping of Document → event → hook classes.
 * Loaded from hooks.json at app bootstrap.
 */
public class HookRegistry {

    // Example structure:
    // LoanDocument -> { onCreate -> [hook1, hook2], onDelete -> [hook3] }
    private final Map<String, Map<String, List<String>>> registry = new HashMap<>();

    public void register(String docType, String event, List<String> hookClassNames) {
        registry
            .computeIfAbsent(docType, d -> new HashMap<>())
            .put(event, hookClassNames);
    }

    public List<String> getHooks(String docType, String event) {
        return registry
            .getOrDefault(docType, Collections.emptyMap())
            .getOrDefault(event, Collections.emptyList());
    }

    public Set<String> getRegisteredDocs() {
        return registry.keySet();
    }

    public Set<String> getRegisteredEvents(String docType) {
        return registry.getOrDefault(docType, Collections.emptyMap()).keySet();
    }
}
```

---

## 🔹 HookManager

```java
package com.baobab.core.hooks;

import com.baobab.core.documents.BaobabDocument;
import org.springframework.context.ApplicationContext;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Executes hooks for document events.
 * Supports both Spring beans and reflection-created classes.
 * Hooks are cached after first resolution.
 */
public class HookManager {

    private final HookRegistry registry;
    private final ApplicationContext context;

    // Cache: className -> resolved hook instance
    private final Map<String, BaobabHook<?>> cache = new ConcurrentHashMap<>();

    public HookManager(HookRegistry registry, ApplicationContext context) {
        this.registry = registry;
        this.context = context;
    }

    @SuppressWarnings("unchecked")
    public <T extends BaobabDocument> void fire(String docType, String event, T document) {
        List<String> hookClasses = registry.getHooks(docType, event);

        for (String hookClassName : hookClasses) {
            try {
                BaobabHook<T> hook = (BaobabHook<T>) cache.computeIfAbsent(
                        hookClassName,
                        this::resolveHook
                );
                hook.execute(document);
            } catch (Exception e) {
                throw new RuntimeException(
                    "Failed to execute hook: " + hookClassName +
                    " for " + docType + "." + event, e
                );
            }
        }
    }

    private BaobabHook<?> resolveHook(String className) {
        try {
            Class<?> clazz = Class.forName(className);

            // Prefer Spring bean if available
            String[] beanNames = context.getBeanNamesForType(clazz);
            if (beanNames.length > 0) {
                return (BaobabHook<?>) context.getBean(clazz);
            }

            // Otherwise create directly
            return (BaobabHook<?>) clazz.getDeclaredConstructor().newInstance();

        } catch (Exception e) {
            throw new RuntimeException("Failed to resolve hook class: " + className, e);
        }
    }
}
```

---

## 🔹 Example `hooks.json`

```json
{
  "LoanDocument": {
    "onCreate": [
      "com.baobab.apps.analytics.hooks.LoanAnalyticsHook", 
      "com.baobab.apps.notifications.hooks.LoanNotificationHook"
    ],
    "onDelete": [
      "com.baobab.apps.audit.hooks.LoanAuditHook"
    ]
  },
  "InvoiceDocument": {
    "onCreate": [
      "com.baobab.apps.finance.hooks.InvoiceFinanceHook"
    ]
  }
}
```

---

## 🔹 Example Hooks

### Bean-managed hook (with repository)

```java
package com.baobab.apps.analytics.hooks;

import com.baobab.core.documents.LoanDocument;
import com.baobab.core.hooks.BaobabHook;
import org.springframework.stereotype.Service;

@Service
public class LoanAnalyticsHook implements BaobabHook<LoanDocument> {

    private final LoanRepository loanRepo;

    public LoanAnalyticsHook(LoanRepository loanRepo) {
        this.loanRepo = loanRepo;
    }

    @Override
    public void execute(LoanDocument document) {
        System.out.println("Analytics: Loan created -> " + document.getName());
        loanRepo.saveAnalytics(document);
    }
}
```

### Non-bean hook (simple, no DI)

```java
package com.baobab.apps.notifications.hooks;

import com.baobab.core.documents.LoanDocument;
import com.baobab.core.hooks.BaobabHook;

public class LoanNotificationHook implements BaobabHook<LoanDocument> {
    @Override
    public void execute(LoanDocument document) {
        System.out.println("Notification sent for Loan -> " + document.getName());
    }
}
```

---

✅ **Key takeaways**

* Registry is **document → event → hook list**.
* Manager resolves hook classes once, then caches.
* Hooks can be **Spring beans** (full DI) or **plain classes** (lightweight).
* Devs only define hooks.json + implement hook classes.
* Core always fires hooks by `(docType, event)` at key lifecycle points (e.g., `onCreate`, `onUpdate`).
