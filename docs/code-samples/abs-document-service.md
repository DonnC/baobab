Alright 🚀 let’s now close the loop: how **`AbsDocumentService`** triggers the hooks at the right points.
We’ll make sure it uses the `HookManager.fire(..)` with the `(docType, event, document)` contract.

---

Got it 👍 — let’s make the `AbsDocumentService` much easier to **read and follow**.
I’ll split it into clear **sections**, format the code properly, and keep comments concise but meaningful.

Here’s the **revised and formatted version**:

---

```java
// File: src/main/java/zw/co/dcl/baobab/core/service/AbsDocumentService.java
package zw.co.dcl.baobab.core.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.Getter;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.annotation.Transactional;
import zw.co.dcl.baobab.core.exception.AccessDeniedException;
import zw.co.dcl.baobab.core.hook.HookManager;
import zw.co.dcl.baobab.core.local.BaobabLocal;
import zw.co.dcl.baobab.core.model.dto.BaobabDocument;
import zw.co.dcl.baobab.core.model.entity.Document;
import zw.co.dcl.baobab.core.model.entity.DocumentRecord;
import zw.co.dcl.baobab.core.real.RealtimeEventManager;
import zw.co.dcl.baobab.core.registry.DocumentServiceRegistry;
import zw.co.dcl.baobab.core.repo.DocumentDefinitionRepository;
import zw.co.dcl.baobab.core.repo.DocumentRecordRepository;
import zw.co.dcl.baobab.core.security.BaobabSecurityService;
import zw.co.dcl.baobab.core.whitelist.Whitelisted;

import javax.annotation.PostConstruct;
import java.lang.reflect.Method;
import java.util.*;

/**
 * Abstract base service for all documents.
 *
 * - Provides default CRUD lifecycle (insert, save, delete, reload).
 * - Coordinates with hooks, security, realtime, and service registry.
 * - Subclasses are Spring @Service beans (so devs can inject their own repos/services).
 * - Devs can override lifecycle hooks (beforeValidate, validate, beforeSave, etc).
 *
 * Example:
 *   @Service
 *   public class LoanService extends AbsDocumentService<LoanDocument> {
 *       public LoanService(DocumentRecordRepository repo) {
 *           super(repo, LoanDocument.class);
 *       }
 *
 *       @Override
 *       protected void validate(LoanDocument doc) {
 *           if (doc.getAmount() <= 0) throw new RuntimeException("Loan must be > 0");
 *       }
 *   }
 */
@Slf4j
public abstract class AbsDocumentService<T extends BaobabDocument> {

    // ========= Core state =========
    protected final DocumentRecordRepository recordRepository;

    @Getter
    protected final Class<T> docClass;

    protected final ObjectMapper objectMapper = new ObjectMapper();

    // ========= Dependencies (autowired) =========
    @Autowired protected HookManager hookManager;
    @Autowired protected DocumentDefinitionRepository documentDefinitionRepository;
    @Autowired protected DocumentServiceRegistry serviceRegistry;
    @Autowired protected BaobabSecurityService securityService;
    @Autowired protected RealtimeEventManager realtimeEventManager;

    // ========= Constructor =========
    protected AbsDocumentService(DocumentRecordRepository repo, Class<T> docClass) {
        this.recordRepository = repo;
        this.docClass = docClass;
    }

    // Register this service in registry once Spring instantiates it
    @PostConstruct
    protected void register() {
        serviceRegistry.registerService(docClass, this);
        log.debug("Registered service [{}] for document [{}]",
                  getClass().getSimpleName(), docClass.getSimpleName());
    }

    // ========= Lifecycle hooks (override in subclass if needed) =========
    protected void beforeValidate(T doc) {}
    protected void validate(T doc) {}
    protected void beforeSave(T doc) {}
    protected void onChange(T doc) {}
    protected void beforeDelete(T doc) {}
    protected void afterDelete(T doc) {}
    protected void afterInsert(T doc) {}
    protected void afterUpdate(T doc) {}

    // ========= CRUD =========

    /** Insert new document */
    @Transactional
    public T insert(T doc) {
        checkPermission("create", null);

        beforeValidate(doc);
        hookManager.fireHooks(doc, "before_validate");

        validate(doc);
        hookManager.fireHooks(doc, "validate");

        beforeSave(doc);
        hookManager.fireHooks(doc, "before_save");

        // persist
        Document entityMeta = getDocumentMeta();
        DocumentRecord record = new DocumentRecord();
        record.setDocument(entityMeta);
        if (record.getData() == null) record.setData(new LinkedHashMap<>());
        doc.writeToEntity(record);

        DocumentRecord saved = recordRepository.save(record);

        // hydrate DTO
        doc.loadFromEntity(saved);
        doc.setController(this);

        afterInsert(doc);
        onChange(doc);
        hookManager.fireHooks(doc, "on_change");

        realtimeEventManager.publishDocType(doc, "after_insert");
        realtimeEventManager.publishDocId(doc, "after_insert");

        return doc;
    }

    /** Save (update) existing document */
    @Transactional
    public T save(T doc) {
        if (doc.getId() == null) return insert(doc);

        checkPermission("write", doc.getId());

        beforeValidate(doc);
        hookManager.fireHooks(doc, "before_validate");

        validate(doc);
        hookManager.fireHooks(doc, "validate");

        beforeSave(doc);
        hookManager.fireHooks(doc, "before_save");

        DocumentRecord record = recordRepository.findById(doc.getId())
            .orElseThrow(() -> new RuntimeException(getDocName() + " not found: " + doc.getId()));

        if (record.getData() == null) record.setData(new LinkedHashMap<>());
        doc.writeToEntity(record);

        DocumentRecord saved = recordRepository.save(record);

        doc.loadFromEntity(saved);
        doc.setController(this);

        afterUpdate(doc);
        onChange(doc);
        hookManager.fireHooks(doc, "on_change");

        realtimeEventManager.publishDocType(doc, "after_update");
        realtimeEventManager.publishDocId(doc, "after_update");

        return doc;
    }

    /** Delete document */
    @Transactional
    public void delete(T doc) {
        checkPermission("delete", doc.getId());

        beforeDelete(doc);
        hookManager.fireHooks(doc, "before_delete");

        DocumentRecord record = recordRepository.findById(doc.getId())
            .orElseThrow(() -> new RuntimeException(getDocName() + " not found: " + doc.getId()));

        recordRepository.delete(record);

        afterDelete(doc);
        hookManager.fireHooks(doc, "after_delete");

        realtimeEventManager.publishDocType(doc, "after_delete");
        realtimeEventManager.publishDocId(doc, "after_delete");
    }

    /** Reload typed DTO from DB */
    @Transactional(readOnly = true)
    public T reload(Long id) {
        DocumentRecord record = recordRepository.findById(id)
            .orElseThrow(() -> new RuntimeException(getDocName() + " not found: " + id));

        T doc = instantiateDoc();
        doc.loadFromEntity(record);
        doc.setController(this);
        return doc;
    }

    // ========= Whitelisted method calls =========

    public Object callWhitelistedMethod(String methodName, Map<String, Object> params) {
        Method method = findWhitelistedMethod(methodName);
        if (method == null) throw new RuntimeException("Not whitelisted: " + methodName);

        try {
            Object[] args = buildArgs(method, params);

            // security: if doc arg exists
            for (Object a : args) {
                if (a != null && docClass.isInstance(a)) {
                    T d = (T) a;
                    checkPermission("write", d.getId());
                }
            }

            return method.invoke(this, args);

        } catch (Exception e) {
            throw new RuntimeException("Failed invoking " + methodName, e);
        }
    }

    private Method findWhitelistedMethod(String methodName) {
        for (Method m : getClass().getMethods()) {
            if (m.getName().equals(methodName) && m.isAnnotationPresent(Whitelisted.class)) {
                return m;
            }
        }
        return null;
    }

    private Object[] buildArgs(Method method, Map<String, Object> params) throws Exception {
        var ptypes = method.getParameterTypes();
        Object[] args = new Object[ptypes.length];

        for (int i = 0; i < ptypes.length; i++) {
            Class<?> pt = ptypes[i];

            if (pt.isAssignableFrom(docClass)) {
                Long id = Long.valueOf(params.get("id").toString());
                args[i] = reload(id);
            } else if (Map.class.isAssignableFrom(pt)) {
                args[i] = params != null ? params : Collections.emptyMap();
            } else {
                String pname = method.getParameters()[i].getName();
                Object val = params != null ? params.get(pname) : null;
                args[i] = val != null ? objectMapper.convertValue(val, pt) : null;
            }
        }
        return args;
    }

    // ========= Helpers =========

    protected String getDocName() {
        return docClass.getSimpleName();
    }

    protected T instantiateDoc() {
        try {
            T doc = docClass.getDeclaredConstructor().newInstance();
            doc.setController(this);
            return doc;
        } catch (Exception e) {
            throw new RuntimeException("Failed to instantiate " + docClass.getName(), e);
        }
    }

    protected Document getDocumentMeta() {
        return documentDefinitionRepository.findByName(getDocName())
            .orElseThrow(() -> new RuntimeException("Doc definition not found: " + getDocName()));
    }

    private void checkPermission(String action, Long id) {
        var user = BaobabLocal.get().getCurrentUser();
        if (!securityService.can(user, getDocName(), id, action)) {
            throw new AccessDeniedException("Not allowed to " + action + " " + getDocName());
        }
    }
}
```

---

✨ Key Improvements:

* **Sections**: State, Dependencies, Constructor, Lifecycle, CRUD, Whitelisted methods, Helpers.
* **Compact hooks** but clear order.
* **Security check** factored into `checkPermission`.
* **Better formatting** for readability.

---


## 🔹 AbsDocumentService (updated with hooks)

```java
package com.baobab.core.service;

import com.baobab.core.documents.BaobabDocument;
import com.baobab.core.hooks.HookManager;
import com.baobab.core.repository.DbRepository;
import org.springframework.transaction.annotation.Transactional;

/**
 * Base service for all documents.
 * Handles CRUD and lifecycle hooks.
 */
public abstract class AbsDocumentService<T extends BaobabDocument> {

    private final DbRepository repository;
    private final HookManager hookManager;
    private final Class<T> docClass;

    protected AbsDocumentService(DbRepository repository,
                                 HookManager hookManager,
                                 Class<T> docClass) {
        this.repository = repository;
        this.hookManager = hookManager;
        this.docClass = docClass;
    }

    /**
     * Save or update a document.
     */
    @Transactional
    public T save(T document) {
        String docType = docClass.getSimpleName();

        // 🔹 BEFORE SAVE HOOK
        hookManager.fire(docType, "beforeSave", document);

        if (document.getId() == null) {
            // 🔹 BEFORE CREATE
            hookManager.fire(docType, "beforeCreate", document);
        } else {
            // 🔹 BEFORE UPDATE
            hookManager.fire(docType, "beforeUpdate", document);
        }

        // 🔹 Persist
        repository.save(document);

        if (document.getId() == null) {
            // just persisted → now has an ID
            // 🔹 AFTER CREATE
            hookManager.fire(docType, "afterCreate", document);
        } else {
            // 🔹 AFTER UPDATE
            hookManager.fire(docType, "afterUpdate", document);
        }

        // 🔹 AFTER SAVE HOOK
        hookManager.fire(docType, "afterSave", document);

        return document;
    }

    /**
     * Delete a document.
     */
    @Transactional
    public void delete(T document) {
        String docType = docClass.getSimpleName();

        // 🔹 BEFORE DELETE
        hookManager.fire(docType, "beforeDelete", document);

        repository.delete(document);

        // 🔹 AFTER DELETE
        hookManager.fire(docType, "afterDelete", document);
    }

    public T findById(Long id) {
        return repository.findById(id, docClass);
    }
}
```

---

## 🔹 HookManager firing points

* `beforeSave` (always)
* `beforeCreate` vs `beforeUpdate` (branch by `id`)
* `afterCreate` vs `afterUpdate`
* `afterSave` (always)
* `beforeDelete` / `afterDelete`

---

## 🔹 Example in action

### 1. hooks.json

```json
{
  "LoanDocument": {
    "beforeCreate": [
      "com.baobab.apps.analytics.hooks.LoanAnalyticsHook"
    ],
    "afterCreate": [
      "com.baobab.apps.notifications.hooks.LoanNotificationHook"
    ]
  }
}
```

### 2. Flow when `loanService.save(new LoanDocument(...))` is called:

1. `beforeSave` → runs any pre-save hooks.
2. `beforeCreate` → analytics hook fires.
3. Repository persists loan.
4. `afterCreate` → notification hook fires.
5. `afterSave` → final post-save hooks.

---

✅ This ties together:

* **BaobabDocument** → typed doc.
* **AbsDocumentService** → lifecycle orchestration.
* **HookManager** → resolves and runs hooks.
* **HookRegistry** → maps docType+event → hook classes.
