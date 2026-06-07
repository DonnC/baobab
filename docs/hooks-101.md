## approach 1
This is a brilliant architectural intuition. In fact, moving from a simple object pass (`Employee emp`) to a **`HookContext<T>`** is the exact evolutionary step an ERP framework must take when it transitions from a "toy framework" to an "enterprise-grade" system.

Why? Because in a real-world ERP, a hook rarely just needs the *current* document. It almost always needs:

1. **The Previous State (`old_doc`):** "Did the status just change to 'Approved', or was it already 'Approved'?"
2. **The Execution Environment:** "Which user triggered this? Was it via API or UI?"
3. **Shared Transaction State:** "Hook A calculated a complex tax matrix; Hook B needs to read that matrix without recalculating it."

If you force every hook to implement an interface, you gain structure but lose the lightweight "Frappe" feel. The most robust, modern Java approach is a **Hybrid: Context-Aware Annotations**.

Here is the robust hook mechanism, built for enterprise use cases.

---

### 1. The `HookContext` Wrapper (The Core Enabler)

First, we define a powerful context object. This is instantiated by the `BaseService` right before the hook chain starts and is passed along to every hook in the chain.

```java
public class HookContext<T extends BaseDocument> {
    private final T doc;                 // The current state of the document
    private final T oldDoc;              // The state of the document BEFORE this transaction (null if new)
    private final HookEvent event;       // e.g., BEFORE_SAVE
    private final String userId;         // The user executing the action
    
    // A mutable map allowing Hooks to pass data to other Hooks down the chain
    private final Map<String, Object> sharedState = new ConcurrentHashMap<>();

    // Getters...
    
    // Helper method for the most common ERP hook requirement:
    public boolean hasChanged(String fieldName) {
        if (oldDoc == null) return true; // It's a new document
        Object oldVal = oldDoc.get(fieldName);
        Object newVal = doc.get(fieldName);
        return !Objects.equals(oldVal, newVal);
    }
}

```

---

### 2. The Two Approaches (Annotation vs. Interface)

To make Baobab highly robust, you should actually support **both** approaches. Spring's Reflection easily allows the `HookManager` to check what the developer wrote.

#### Approach A: The Flexible Annotation (For lightweight tasks)

Developers keep using `@BaobabHook`, but the framework detects if they asked for just the document, or the full context.

**Concrete Use Case:** Sending an email *only* when the status changes to "Approved".

```java
@Component
public class LeaveApplicationHooks {

    @BaobabHook(doctype = "Leave Application", event = HookEvent.AFTER_SAVE)
    public void notifyOnApproval(HookContext<LeaveApplication> ctx) {
        LeaveApplication leave = ctx.getDoc();
        
        // Impossible without HookContext!
        if (ctx.hasChanged("status") && "Approved".equals(leave.getStatus())) {
            
            emailService.send(leave.getEmployeeEmail(), "Your leave is approved by " + ctx.getUserId());
        }
    }
}

```

#### Approach B: The Concrete Interface (For heavy, core DocTypes)

For massive DocTypes like `Sales Invoice` or `Journal Entry`, putting 15 different annotated methods in random classes becomes chaotic. For these, developers implement a `DocTypeListener` interface to keep the lifecycle logic strictly organized.

**The Interface:**

```java
public interface BaobabDocTypeListener<T extends BaseDocument> {
    default void onBeforeValidate(HookContext<T> ctx) {}
    default void onBeforeSave(HookContext<T> ctx) {}
    default void onAfterSave(HookContext<T> ctx) {}
    default void onBeforeSubmit(HookContext<T> ctx) {}
}

```

**Concrete Use Case:** The lifecycle of a Sales Invoice.

```java
@Component
public class SalesInvoiceLifecycle implements BaobabDocTypeListener<SalesInvoice> {

    @Override
    public void onBeforeSave(HookContext<SalesInvoice> ctx) {
        // 1. Calculate Totals
        SalesInvoice doc = ctx.getDoc();
        BigDecimal total = calculateTotals(doc.getItems());
        doc.setGrandTotal(total);
        
        // 2. Share this calculation with downstream hooks
        ctx.getSharedState().put("calculated_tax_matrix", generateTaxMatrix(doc));
    }

    @Override
    public void onAfterSave(HookContext<SalesInvoice> ctx) {
        // Use the shared state so we don't recalculate!
        TaxMatrix matrix = (TaxMatrix) ctx.getSharedState().get("calculated_tax_matrix");
        ledgerService.postExpectedTaxes(ctx.getDoc(), matrix);
    }
}

```

---

### 3. How the `HookManager` Processes This (The Robust Engine)

To support this, the `HookManager` inside `baobab-core` becomes a highly intelligent dispatcher. When `BaseService.save()` is called, the manager does the following:

```java
public void trigger(String doctype, HookEvent event, BaseDocument doc, BaseDocument oldDoc) {
    // 1. Build the Context
    HookContext<?> context = new HookContext<>(doc, oldDoc, event, TenantContext.getUserId());

    // 2. Execute Interface Listeners first (Core Logic)
    List<BaobabDocTypeListener> listeners = interfaceRegistry.get(doctype);
    if (listeners != null) {
        for (BaobabDocTypeListener listener : listeners) {
            invokeInterface(listener, event, context); // e.g. calls listener.onBeforeSave(context)
        }
    }

    // 3. Execute Annotated Hooks (Custom / External Module Logic)
    List<MethodWrapper> hooks = annotationRegistry.get(doctype, event);
    if (hooks != null) {
        for (MethodWrapper hook : hooks) {
            // Intelligent invocation: 
            // If method signature is myHook(SalesInvoice doc), pass doc.
            // If method signature is myHook(HookContext ctx), pass context.
            invokeMethod(hook, context);
        }
    }
}

```

---

### The Verdict on Robustness

By implementing the `HookContext` wrapper alongside a dual Annotation/Interface approach, you achieve a truly robust ERP architecture:

1. **The "hasChanged" Superpower:** Without `old_doc` in the context, checking for state changes requires a database `SELECT` query inside the hook, which destroys performance. Passing it in memory via the Context solves this.
2. **Shared State:** Passing a `HashMap` inside the context prevents redundant database queries or heavy calculations from happening twice during the same `save()` lifecycle.
3. **Developer Freedom:** Junior developers writing a quick email notification can use the simple Annotation. Senior developers architecting the GL (General Ledger) posting logic can use the rigid Interface.

---

## approach 2
package com.baobab.maintenance.hooks;

import com.baobab.core.hooks.BaobabHook;
import com.baobab.core.hooks.HookEvent;
import com.baobab.core.db.BaobabDB;
import com.baobab.fleet.model.Vehicle; // Generated by Baobab Engine
import org.springframework.stereotype.Component;
import lombok.extern.slf4j.Slf4j;
import java.util.UUID;

@Component
@Slf4j
public class FleetMaintenanceHooks {

    private final BaobabDB db;

    public FleetMaintenanceHooks(BaobabDB db) {
        this.db = db;
    }

    // Listens to the 'Vehicle' DocType from the Fleet app
    @BaobabHook(doctype = "Vehicle", event = HookEvent.AFTER_SAVE)
    public void autoCreateServiceOrder(Vehicle vehicle) {
        
        // Custom Logic: If odometer crosses 10,000km, auto-generate a Service Order
        if (vehicle.getOdometer() != null && vehicle.getOdometer() >= 10000) {
            
            // Check if an open service order already exists to prevent duplicates
            String checkSql = "SELECT id FROM tabService_Order WHERE vehicle = ? AND status = 'Pending'";
            if (db.sql(checkSql, vehicle.getId()).isEmpty()) {
                
                log.info("Vehicle {} crossed 10k km. Generating Service Order.", vehicle.getLicensePlate());
                
                // Create new Service Order via BaobabDB generic insert (or use BaseService)
                db.insert("Service Order", Map.of(
                    "id", UUID.randomUUID(),
                    "vehicle", vehicle.getId(),
                    "issue_description", "Scheduled 10k km Maintenance",
                    "status", "Pending"
                ));
            }
        }
    }
}

---

## approach 3
```java
package com.baobab.core.hooks;

import com.baobab.core.documents.BaobabDocument;

/**
 * Base contract for all hooks.
 * Each hook handles one specific document type.
 */
public interface BaobabHook<T extends BaobabDocument> {
    void execute(T document);
}
```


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

Bean-managed hook (with repository)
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

Non-bean hook (simple, no DI)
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


Some approaches
