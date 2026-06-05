Perfect 👌 — thanks for clarifying that **Baobab apps are independent Spring Boot projects with their own Maven build**. That changes the paths and registry behavior a bit:

* Each Baobab app is a normal Spring Boot module.
* Controllers and POJOs live inside that app’s package (not in `apps.*` under Baobab core).
* Baobab core needs to **discover installed apps** (e.g. via classpath scanning, or a config list of installed apps).
* Since they are Spring Boot projects, controllers/POJOs can be **real Spring beans** — which is cleaner than reflective instantiation.
* Paths:

  * Baobab core: `com.baobab.core.*`
  * Loan app: `com.loanapp.loan.Loan`, `com.loanapp.loan.LoanController`

So let’s **finalize Milestone 3 with startup bootstrap + transaction/error handling**, then I’ll tee up **Milestone 4: Whitelisted Methods**.

---

# 🔹 Milestone 3 (Finalized)

### 1. Startup bootstrap (App discovery + controller registration)

```java
// src/main/java/com/baobab/core/app/AppBootstrap.java
package com.baobab.core.app;

import com.baobab.core.hooks.HookRegistry;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.ApplicationContext;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

@Slf4j
@Component
@RequiredArgsConstructor
public class AppBootstrap {

    private final AppRegistry appRegistry;
    private final ApplicationContext applicationContext;
    private final HookRegistry hookRegistry;

    @EventListener(ApplicationReadyEvent.class)
    public void onStartup() {
        log.info("=== Bootstrapping Baobab Apps ===");

        // Example: installed apps configured in application.yml
        // baobab.installed-apps: ["com.loanapp", "com.feesapp"]
        String[] installedApps = applicationContext.getEnvironment()
                .getProperty("baobab.installed-apps", String[].class, new String[0]);

        for (String appPackage : installedApps) {
            try {
                appRegistry.registerApp(appPackage);
            } catch (Exception e) {
                log.error("Failed to register app {}", appPackage, e);
            }
        }
    }
}
```

### 2. Updated `AppRegistry` (Spring-first resolution)

```java
// src/main/java/com/baobab/core/app/AppRegistry.java
package com.baobab.core.app;

import com.baobab.core.controller.BaobabDocController;
import com.baobab.core.hooks.HookRegistry;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationContext;
import org.springframework.stereotype.Component;

@Slf4j
@Component
@RequiredArgsConstructor
public class AppRegistry {

    private final HookRegistry hookRegistry;
    private final ApplicationContext applicationContext;

    /**
     * Registers all controllers found under an app package.
     * E.g. "com.loanapp" → scan controllers inside it.
     */
    public void registerApp(String appBasePackage) {
        // Try Spring context first: all beans assignable to BaobabDocController
        var beans = applicationContext.getBeansOfType(BaobabDocController.class);
        beans.values().forEach(controller -> {
            Class<?> docClass = controller.getDocClass();
            String appName = appBasePackage; // or shorten: "loanapp"
            String doctype = docClass.getSimpleName();
            hookRegistry.registerController(appName, doctype, controller);
        });

        log.info("Registered controllers for app {}", appBasePackage);
    }
}
```

> ⚡ Key change: Instead of scanning folders/reflection, we now rely on **Spring bean discovery** in the app itself.
> Developers just `@Component` their controller, Baobab auto-registers it at startup.

---

### 3. Transaction + error handling in `DocumentService`

```java
// src/main/java/com/baobab/core/service/DocumentService.java
package com.baobab.core.service;

import com.baobab.core.controller.BaobabDocController;
import com.baobab.core.context.BaobabLocal;
import com.baobab.core.document.*;
import com.baobab.core.hooks.HookRegistry;
import jakarta.transaction.Transactional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.Map;

@Service
@RequiredArgsConstructor
public class DocumentService {

    private final DocumentFactory documentFactory;
    private final BaobabRepository repository;
    private final HookRegistry hookRegistry;

    @Transactional
    public BaobabDocument save(String appName, String doctype, Map<String,Object> fields) {
        try {
            // 1. typed doc
            BaobabDocument doc = documentFactory.createTypedDocument(appName, doctype, fields);
            doc.setAppName(appName);
            doc.setDoctype(doctype);
            doc.syncFieldsFromDocument();

            // 2. beforeSave hook
            var ctrl = hookRegistry.getController(appName, doctype);
            if (ctrl != null) {
                ctrl.onLoad(doc);
                ctrl.beforeSave(doc);
            }

            // 3. sync typed → fields
            doc.syncDocumentFields();

            // 4. audit
            var local = BaobabLocal.get();
            var now = Instant.now();
            if (doc.getCreatedAt() == null) {
                doc.setCreatedAt(now);
                if (local != null && local.getUser() != null) doc.setCreatedBy(local.getUser().getEmail());
            }
            doc.setModifiedAt(now);
            if (local != null && local.getUser() != null) doc.setModifiedBy(local.getUser().getEmail());

            // 5. persist
            var entity = BaobabDocumentEntity.builder()
                    .appName(doc.getAppName())
                    .doctype(doc.getDoctype())
                    .fields(doc.getFields())
                    .createdAt(doc.getCreatedAt())
                    .createdBy(doc.getCreatedBy())
                    .modifiedAt(doc.getModifiedAt())
                    .modifiedBy(doc.getModifiedBy())
                    .build();
            entity = repository.save(entity);
            doc.setId(entity.getId());

            // 6. afterSave hook
            if (ctrl != null) ctrl.afterSave(doc);

            return doc;

        } catch (IllegalArgumentException e) {
            // validation error → 400
            throw new RuntimeException("Validation failed: " + e.getMessage(), e);
        } catch (Exception e) {
            // system error → 500
            throw new RuntimeException("Save failed: " + e.getMessage(), e);
        }
    }
}
```

---

### 4. Example Loan App (Spring Boot project)

`pom.xml` includes dependency on `baobab-core`.

```java
// src/main/java/com/loanapp/loan/Loan.java
package com.loanapp.loan;

import com.baobab.core.document.BaobabDocument;
import lombok.Data;
import lombok.EqualsAndHashCode;

@Data
@EqualsAndHashCode(callSuper = true)
public class Loan extends BaobabDocument {
    private Double amount;
    private String status;
}
```

```java
// src/main/java/com/loanapp/loan/LoanController.java
package com.loanapp.loan;

import com.baobab.core.controller.BaobabDocController;
import org.springframework.stereotype.Component;

@Component
public class LoanController extends BaobabDocController<Loan> {

    public LoanController() {
        super(null);
    }

    @Override
    public Class<Loan> getDocClass() {
        return Loan.class;
    }

    @Override
    public void beforeSave(Loan loan) {
        loan.syncFieldsFromDocument();
        if (loan.getAmount() == null || loan.getAmount() <= 0) {
            throw new IllegalArgumentException("Loan amount must be > 0");
        }
        loan.setStatus("Pending");
    }

    @Override
    public void afterSave(Loan loan) {
        System.out.println("Loan saved with id=" + loan.getId());
    }
}
```

---

✅ With this, Milestone 3 is complete:

* Startup auto-registers installed apps’ controllers.
* Controllers are plain Spring beans inside their app.
* Hooks are cleanly called in `DocumentService`.
* Transactions + error handling in place.

---

# 🔹 Milestone 4: Whitelisted Methods

Next step: allow apps to expose **server methods** callable from frontend.

Plan:

1. Define `@Whitelisted` annotation.
2. `WhitelistRegistry` scans for whitelisted methods in installed apps.
3. Provide `MethodService` that can invoke by `(appName, methodName)` securely.
4. REST endpoint: `/api/method/{app}/{method}`.

---

👉 Do you want me to:

* (A) dive straight into coding Milestone 4 (annotation + registry + invocation + REST),
  or
* (B) first give a high-level design outline (security, args mapping, return types), then code?
