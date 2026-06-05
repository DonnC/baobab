Got it 👍 Let’s thoughtfully design **DbRepository** as the “core persistence layer” of Baobab.
We’ll support:

1. **Typed operations** for normal developers → CRUD on `BaobabDocument`.
2. **Super dev mode** → ability to execute raw/native queries safely.
3. **Extensibility** → repositories don’t need to be rewritten for each document type.
4. **Consistency** → `save`, `delete`, `findById` work uniformly.

---

# 🔹 `DbRepository`

```java
package com.baobab.core.repository;

import com.baobab.core.documents.BaobabDocument;
import com.baobab.core.persistence.DocumentRecord;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import jakarta.persistence.Query;
import jakarta.transaction.Transactional;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

/**
 * Central repository for managing Baobab documents.
 * Supports both high-level CRUD and low-level native queries (for super devs).
 */
@Repository
public class DbRepository {

    @PersistenceContext
    private EntityManager entityManager;

    private static final ObjectMapper MAPPER = new ObjectMapper();

    // ==============================
    // CRUD API (for normal devs)
    // ==============================

    /**
     * Save or update a BaobabDocument.
     */
    @Transactional
    public <T extends BaobabDocument> T save(T document) {
        DocumentRecord record = new DocumentRecord();

        if (document.getId() != null) {
            // load existing
            record = entityManager.find(DocumentRecord.class, document.getId());
            if (record == null) {
                throw new IllegalStateException("Document not found for update: " + document.getId());
            }
        }

        document.writeToEntity(record);

        if (record.getId() == null) {
            entityManager.persist(record);
        } else {
            record = entityManager.merge(record);
        }

        document.loadFromEntity(record); // sync assigned ID and metadata
        return document;
    }

    /**
     * Delete a BaobabDocument.
     */
    @Transactional
    public <T extends BaobabDocument> void delete(T document) {
        if (document.getId() == null) return;

        DocumentRecord record = entityManager.find(DocumentRecord.class, document.getId());
        if (record != null) {
            entityManager.remove(record);
        }
    }

    /**
     * Find by ID and map into a BaobabDocument subclass.
     */
    public <T extends BaobabDocument> T findById(Long id, Class<T> docClass) {
        DocumentRecord record = entityManager.find(DocumentRecord.class, id);
        if (record == null) return null;

        try {
            T doc = docClass.getDeclaredConstructor().newInstance();
            doc.loadFromEntity(record);
            return doc;
        } catch (Exception e) {
            throw new RuntimeException("Failed to map DocumentRecord → " + docClass.getSimpleName(), e);
        }
    }

    /**
     * List all documents of a given type.
     */
    public <T extends BaobabDocument> List<T> findAll(Class<T> docClass) {
        String doctype = docClass.getSimpleName();
        List<DocumentRecord> records = entityManager
                .createQuery("SELECT r FROM DocumentRecord r WHERE r.doctype = :doctype", DocumentRecord.class)
                .setParameter("doctype", doctype)
                .getResultList();

        return records.stream().map(record -> {
            try {
                T doc = docClass.getDeclaredConstructor().newInstance();
                doc.loadFromEntity(record);
                return doc;
            } catch (Exception e) {
                throw new RuntimeException("Failed to instantiate " + docClass.getSimpleName(), e);
            }
        }).toList();
    }

    // ==============================
    // Super Dev API (low-level)
    // ==============================

    /**
     * Run a native SQL query for reads.
     * (Super devs only — use cautiously)
     */
    @SuppressWarnings("unchecked")
    public List<Object[]> runNativeQuery(String sql, Object... params) {
        Query query = entityManager.createNativeQuery(sql);
        for (int i = 0; i < params.length; i++) {
            query.setParameter(i + 1, params[i]);
        }
        return query.getResultList();
    }

    /**
     * Run a native SQL update/insert/delete.
     * (Super devs only — use cautiously)
     */
    @Transactional
    public int runNativeUpdate(String sql, Object... params) {
        Query query = entityManager.createNativeQuery(sql);
        for (int i = 0; i < params.length; i++) {
            query.setParameter(i + 1, params[i]);
        }
        return query.executeUpdate();
    }

    // ==============================
    // Optional: JPQL for flexibility
    // ==============================

    /**
     * Run a JPQL query with entity mapping.
     */
    public <T> List<T> runJpqlQuery(String jpql, Class<T> resultClass, Object... params) {
        Query query = entityManager.createQuery(jpql, resultClass);
        for (int i = 0; i < params.length; i++) {
            query.setParameter(i + 1, params[i]);
        }
        return query.getResultList();
    }
}
```

---

# 🔹 How this fits

* **Normal Dev Flow**

  * They call `doc.save()` → which internally calls `AbsDocumentService.save()` → which delegates to `DbRepository.save()`.
  * They get back a fully re-synced `BaobabDocument` (with ID + DB state).

* **Super Dev Flow**

  * They bypass doc classes and directly use `DbRepository.runNativeQuery("SELECT * FROM ...")`.
  * Useful for analytics, migrations, bulk ops, debugging.

* **Flexibility**

  * Supports both **high-level object mapping** (for day-to-day doc handling) and **low-level queries** (for power users).

