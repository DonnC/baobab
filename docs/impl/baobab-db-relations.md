You are hitting on the exact friction point that separates a "good" framework from a "great" one.

You are 100% correct. Forcing a developer to manually call `db.get(Merchant.class, merchantId)` every time they need a linked field is tedious. Furthermore, on the reporting side, fetching data piecemeal in Java creates the dreaded **N+1 Query Problem** (making 101 database calls to fetch 100 Vendors and their Merchants).

To make Baobab truly robust for developers and highly performant for the database/reporting engine, we must implement the **"Smart Hydration & Join" Architecture**.

Here is exactly how Baobab handles Link (N:1 / 1:1) relationships across the Database, the POJO, and the Reporting layer.

---

### 1. The Database Level (Foreign Keys & Reporting)

Because the `Merchant` DocType already exists, the database *can* and *should* handle the relational integrity.

When the Migration Engine processes a `Link` field, it does **two things**:

1. It creates the physical `VARCHAR` column to store the ID (e.g., `MERCH-2026-001`).
2. It generates a strict SQL `FOREIGN KEY` constraint to guarantee data integrity at the database level.

**Generated DDL:**

```sql
ALTER TABLE tabVendor ADD COLUMN merchant VARCHAR(255);
ALTER TABLE tabVendor ADD CONSTRAINT fk_vendor_merchant 
    FOREIGN KEY (merchant) REFERENCES tabMerchant(name);

```

**Why this matters for Reporting:** Because there is a real physical column and a real Foreign Key, your reporting engine (or BI tools like Metabase/Tableau) can execute lightning-fast native SQL `JOIN`s:
`SELECT v.name, m.company_name FROM tabVendor v LEFT JOIN tabMerchant m ON v.merchant = m.name;`

---

### 2. The Developer POJO (The Dual-Field Pattern)

To give developers the best experience, the Code Generator creates **both** the String ID and the actual Java Class Reference in the `_Private` class.

```java
// AUTO-GENERATED (Vendor_Private.java)
public abstract class _Vendor_Private extends BaseDocument {

    // 1. The Raw ID (Always populated, very fast)
    private String merchant; 

    // 2. The Hydrated Object Reference (Populated on demand)
    private Merchant merchantDoc; 

    // --- GETTERS & SETTERS ---
    public String getMerchant() { return this.merchant; }
    public void setMerchant(String merchant) { this.merchant = merchant; }

    public Merchant getMerchantDoc() { return this.merchantDoc; }
    public void setMerchantDoc(Merchant merchantDoc) { this.merchantDoc = merchantDoc; }
}

```

This gives the developer total flexibility. If they just need to check if a merchant is assigned, they use `getMerchant()`. If they need the merchant's data, they use `getMerchantDoc()`.

---

### 3. The Fetching Engine (Preventing the N+1 Problem)

How does `merchantDoc` actually get populated without killing performance? `BaobabDB` introduces **Smart Fetching**.

By default, Baobab performs a "Lazy" fetch (only loads the String ID) to keep the system incredibly fast. But the developer can easily ask for an "Eager" fetch, which tells `BaobabDB` to execute an SQL `JOIN` under the hood.

**Developer DX:**

```java
@Service
public class VendorService {
    @Autowired private BaobabDB db;

    public void processVendorStandard(String vendorId) {
        // LAZY FETCH (Default): 1 DB Query
        Vendor v = db.get(Vendor.class, vendorId);
        
        System.out.println(v.getMerchant());    // Outputs: "MERCH-001"
        System.out.println(v.getMerchantDoc()); // Outputs: null (saves memory & CPU)
    }

    public void processVendorWithDetails(String vendorId) {
        // EAGER FETCH: 1 DB Query (Under the hood: SELECT v.*, m.* FROM tabVendor LEFT JOIN...)
        Vendor v = db.get(Vendor.class, vendorId, Fetch.link("merchant"));
        
        System.out.println(v.getMerchantDoc().getCompanyName()); // Outputs: "Acme Corp"
        System.out.println(v.getMerchantDoc().getTaxNumber());   // Outputs: "TAX-998"
    }
}

```

---

### 4. Fetching Lists & Reporting (The "Dot Notation")

When a developer or a UI Report needs to fetch a list of 10,000 vendors and filter them by the linked Merchant's properties, they use **Dot Notation**.

Because `BaobabDB` knows the metadata, it intercepts the dot notation, automatically generates the SQL `LEFT JOIN`, and maps the result.

```java
// Dev wants all Vendors where the linked Merchant's status is 'Active'
List<Vendor> activeVendors = db.getList(
    Vendor.class, 
    Map.of("merchant.status", "Active"), // Dot notation triggers the SQL Join
    Fetch.link("merchant")               // Hydrates the POJOs automatically
);

for (Vendor v : activeVendors) {
    // Beautiful, type-safe developer experience!
    System.out.println("Vendor: " + v.getName() + " -> Merchant: " + v.getMerchantDoc().getCompanyName());
}

```

### 5. The REST API Response (Vant-Flow Integration)

When Vant-Flow requests a record via the API, it can pass a query parameter like `?fetch_links=true`.

**Response without `fetch_links` (Fast, flat response):**

```json
{
  "name": "VND-001",
  "vendor_name": "Tech Supplies Inc",
  "merchant": "MERCH-001"
}

```

**Response WITH `fetch_links=true` (Nested, rich response):**

```json
{
  "name": "VND-001",
  "vendor_name": "Tech Supplies Inc",
  "merchant": "MERCH-001",
  "merchant_doc": {
    "name": "MERCH-001",
    "company_name": "Acme Corp",
    "status": "Active"
  }
}

```

### Summary of Robustness

This architecture satisfies all constraints:

1. **Database Admins** are happy because there are real Foreign Keys and standard `JOIN` capabilities.
2. **Developers** are happy because the POJO has a real class reference (`Merchant`), and they don't have to write raw SQL joins.
3. **Performance** is protected because hydration is "opt-in" (`Fetch.link()`), preventing accidental memory bloat or the N+1 query problem.

---


Handling **1:N (One-to-Many)** relationships—like a `Sales Invoice` with dozens of `Sales Invoice Items`—is the true test of an ERP framework's robustness.

In traditional Java (Hibernate/JPA), this is where developers run into infinite loops, `LazyInitializationException`s, and massive performance degradation.

Baobab handles 1:N (called **Table Fields** or **Child Tables**) using a pattern that is highly optimized for grid-based UI data entry (Vant-Flow) and completely hides the SQL complexity from the Java developer.

Here is exactly how Baobab's 1:N architecture works from the Database up to the REST API.

---

### 1. The Database Level (The Unified Child Pattern)

When a developer creates a DocType called `Sales Invoice Item` and sets it as a "Child Table", Baobab's Migration Engine creates a physical table for it, just like a standard DocType.

However, it injects **four mandatory system columns** to maintain the relationship and UI ordering, along with a strict Foreign Key.

**Generated SQL DDL:**

```sql
CREATE TABLE tabSales_Invoice_Item (
    id UUID PRIMARY KEY,
    name VARCHAR(255) UNIQUE,    -- e.g., "INV-ITEM-001"
    
    -- The 4 Relationship Columns
    parent VARCHAR(255) NOT NULL,       -- Points to the parent's name (e.g., "INV-2026-001")
    parenttype VARCHAR(255) NOT NULL,   -- "Sales Invoice"
    parentfield VARCHAR(255) NOT NULL,  -- "items" (the fieldname in the parent's JSON schema)
    idx INT NOT NULL,                   -- Row order for the UI grid (1, 2, 3...)
    
    -- Business Data (Physical or JSONB)
    item_code VARCHAR(255),
    qty DECIMAL(10,2),
    additional_data JSONB
);

-- The crucial Foreign Key for reporting and integrity
ALTER TABLE tabSales_Invoice_Item ADD CONSTRAINT fk_parent_invoice 
    FOREIGN KEY (parent) REFERENCES tabSales_Invoice(name) ON DELETE CASCADE;

```

### 2. The Developer POJO (The `List<T>` Abstraction)

The code generator sees the `Table` field in the metadata and generates a standard Java `List` inside the `_Private` class.

```java
// AUTO-GENERATED (SalesInvoice_Private.java)
public abstract class _SalesInvoice_Private extends BaseDocument {
    
    // Baobab knows this list maps to tabSales_Invoice_Item where parentfield = "items"
    private List<SalesInvoiceItem> items = new ArrayList<>();
    
    public List<SalesInvoiceItem> getItems() { return this.items; }
    public void setItems(List<SalesInvoiceItem> items) { this.items = items; }
}

```

### 3. The Fetching Engine (Eager, but Batched)

Unlike `Link` fields (N:1) which are Lazy by default to save memory, **Child Tables are Eager by default**. A Sales Invoice is functionally useless without its line items.

When `BaobabDB.get(SalesInvoice.class, id)` is called, Baobab executes **exactly two queries** regardless of how many items there are:

1. `SELECT * FROM tabSales_Invoice WHERE name = ?`
2. `SELECT * FROM tabSales_Invoice_Item WHERE parent = ? ORDER BY idx ASC`

It then uses the `BaobabRowMapper` to hydrate the `SalesInvoiceItem` POJOs and injects them into the `items` List. The developer simply does this:

```java
public void calculateTotals(SalesInvoice invoice) {
    BigDecimal total = BigDecimal.ZERO;
    
    // The items are already fully hydrated and sorted by 'idx'
    for (SalesInvoiceItem item : invoice.getItems()) {
        total = total.add(item.getRate().multiply(item.getQty()));
    }
    invoice.setGrandTotal(total);
}

```

### 4. The Save Lifecycle: The "Delta Engine" (Crucial for Robustness)

This is where Baobab proves its enterprise worth.

When a user opens a Sales Invoice in the Vant-Flow UI, they might delete row 2, edit row 3, and add a new row at the bottom. The frontend sends the entire updated document back to the REST API as a single JSON payload.

**How does Baobab know what to update in the database?** It uses the **Delta Engine**.

When `db.save(invoice)` is called, `BaobabDB` performs a diffing operation inside the `@Transactional` boundary:

1. **Fetch Existing:** It asks the DB: "Give me the IDs of all `SalesInvoiceItem`s currently attached to `INV-001`." (Let's say it finds `A`, `B`, and `C`).
2. **Compare with Payload:** It looks at the `List<SalesInvoiceItem>` from the UI. It sees items `B` (edited), `C` (untouched), and a new item `D` (no ID yet).
3. **Execute SQL Deltas:**
* **DELETE:** Item `A` is missing from the payload. Execute `DELETE FROM tabSales_Invoice_Item WHERE name = 'A'`.
* **UPDATE:** Item `B` and `C` exist. Execute `UPDATE tabSales_Invoice_Item SET qty = ..., idx = ... WHERE name = 'B'`.
* **INSERT:** Item `D` has no ID. Generate a name, set `parent = 'INV-001'`, `idx = 3`, and execute `INSERT`.



**The Developer Experience:**
The developer writes **zero SQL** to manage this complex grid operation. They simply interact with the List.

```java
@BaobabHook(doctype = "Sales Invoice", event = HookEvent.BEFORE_SAVE)
public void enforceMinimumLines(SalesInvoice invoice) {
    if (invoice.getItems().isEmpty()) {
        throw new BaobabException("An invoice must have at least one item.");
    }
    
    // If the developer wants to auto-add an item on the backend, 
    // they just add it to the list. The Delta Engine handles the INSERT.
    if (invoice.getIncludeFreeGift()) {
        SalesInvoiceItem gift = new SalesInvoiceItem();
        gift.setItemCode("FREE-MUG");
        gift.setQty(BigDecimal.ONE);
        invoice.getItems().add(gift);
    }
}

```

### 5. Reporting and Cross-Querying

Because child tables are stored as real relational tables with physical columns and Foreign Keys, reporting is incredibly powerful.

If a developer needs to find all `Sales Invoices` that contain a specific `Item Code` (e.g., Apple Laptops), they don't have to fetch all invoices into memory. `BaobabDB` translates standard queries into `EXISTS` clauses.

```java
// Dev API: Find invoices containing an item code "LAPTOP-APP-01"
List<SalesInvoice> invoices = db.getList(
    SalesInvoice.class,
    Map.of("items.item_code", "LAPTOP-APP-01") // Note the dot notation referring to the child table
);

```

**Generated SQL under the hood:**

```sql
SELECT * FROM tabSales_Invoice parent
WHERE EXISTS (
    SELECT 1 FROM tabSales_Invoice_Item child 
    WHERE child.parent = parent.name 
    AND child.item_code = 'LAPTOP-APP-01'
)
AND parent.tenant_id = 'current_tenant';

```

### Summary of the 1:N Architecture

By combining **Strict System Columns** (`parent`, `idx`), a **Generated `List<T>**`, and the **Delta Engine** during the save phase, Baobab eliminates the complexity of grid management. The UI frontend (Vant-Flow) just sends the final state of the grid, and the Java backend automatically resolves the `INSERT`, `UPDATE`, and `DELETE` statements safely within a single transaction.

---

Here is the complete, consolidated architectural report on how the Baobab framework handles database relationships. This report defines the standard for how metadata, PostgreSQL, the Java POJOs, and the `BaobabDB` service interact to provide a robust, enterprise-grade Developer Experience (DX).

---

# Baobab Relational Architecture Report

**Core Philosophy:** Baobab avoids the heavy overhead of traditional JPA/Hibernate entity graphs (which often lead to `LazyInitializationException` and N+1 query problems). Instead, relationships are strictly defined in the JSON metadata as either **Link Fields (N:1 / 1:1)** or **Table Fields (1:N)**. The framework translates these into optimized SQL, while the Java code generator builds a seamless abstraction for the developer.

---

## PART 1: The "Link" Field (N:1 and 1:1 Relationships)

*Example: A `Vendor` is linked to one `Merchant`.*

### 1. Database Schema

When a Link field is created, Baobab’s Migration Engine creates a physical `VARCHAR` column to store the target document's String ID (Name), and enforces data integrity with a Foreign Key.

```sql
ALTER TABLE tabVendor ADD COLUMN merchant VARCHAR(255);
ALTER TABLE tabVendor ADD CONSTRAINT fk_vendor_merchant 
    FOREIGN KEY (merchant) REFERENCES tabMerchant(name);

```

### 2. The Generated POJO (The Dual-Field Pattern)

To provide flexibility, the generator creates two representations in the `_Private` class: the raw String ID (always available) and the Object Reference (populated on demand).

```java
public abstract class _Vendor_Private extends BaseDocument {
    private String merchant;       // The raw ID: "MERCH-001"
    private Merchant merchantDoc;  // The hydrated object (nullable)
    
    // Getters and Setters...
}

```

### 3. `BaobabDB` Updates: Smart Fetching

By default, Link fields are **Lazy** (only the String ID is fetched). If a developer needs the referenced document, they use the new `Fetch.link()` API to trigger an eager SQL `JOIN` under the hood.

```java
// LAZY: 1 simple query. merchantDoc is null.
Vendor vendor = db.get(Vendor.class, "VND-001");
System.out.println(vendor.getMerchant()); // "MERCH-001"

// EAGER: Uses SQL LEFT JOIN. merchantDoc is fully hydrated.
Vendor vendorEager = db.get(Vendor.class, "VND-001", Fetch.link("merchant"));
System.out.println(vendorEager.getMerchantDoc().getCompanyName()); 

// DOT NOTATION FILTERING: Automatically joins the table to filter results
List<Vendor> activeVendors = db.getList(Vendor.class, 
    Map.of("merchant.status", "Active")
);

```

---

## PART 2: The "Table" Field (1:N Child Tables)

*Example: A `Sales Invoice` contains many `Sales Invoice Items`.*

### 1. Database Schema (The Unified Child Pattern)

Baobab automatically provisions a physical table for the child DocType. It injects four mandatory system columns to bind it to the parent and preserve UI ordering.

```sql
CREATE TABLE tabSales_Invoice_Item (
    id UUID PRIMARY KEY,
    name VARCHAR(255) UNIQUE,
    parent VARCHAR(255) NOT NULL,       -- e.g., "INV-001"
    parenttype VARCHAR(255) NOT NULL,   -- e.g., "Sales Invoice"
    parentfield VARCHAR(255) NOT NULL,  -- e.g., "items"
    idx INT NOT NULL,                   -- Row order
    -- Custom fields...
    qty DECIMAL(10,2)
);
ALTER TABLE tabSales_Invoice_Item ADD CONSTRAINT fk_parent 
    FOREIGN KEY (parent) REFERENCES tabSales_Invoice(name) ON DELETE CASCADE;

```

### 2. The Generated POJO

The generator automatically maps the child table to a `List<T>`.

```java
public abstract class _SalesInvoice_Private extends BaseDocument {
    private List<SalesInvoiceItem> items = new ArrayList<>();
    public List<SalesInvoiceItem> getItems() { return this.items; }
}

```

### 3. `BaobabDB` Updates: The Delta Engine

Unlike Link fields, Child Tables are **Eager by default**. A Sales Invoice is useless without its items.

The biggest update to the `BaobabDB` service is the **Delta Engine** inside the `save()` method. When the Vant-Flow UI sends an updated JSON array of items, the developer does not write any SQL. `BaobabDB` automatically calculates the diff and generates batched statements.

```java
@Transactional
public <T extends BaseDocument> T save(T doc) {
    // 1. Save Parent Document
    persistParent(doc);

    // 2. The Delta Engine for Child Tables
    for (ChildTableMeta tableMeta : doc.getChildTables()) {
        List<BaseDocument> incomingChildren = doc.getChildren(tableMeta.getFieldname());
        List<String> existingNames = getExistingChildNames(doc.getName(), tableMeta.getDoctype());
        
        List<BaseDocument> toInsert = new ArrayList<>();
        List<BaseDocument> toUpdate = new ArrayList<>();
        List<String> toDelete = new ArrayList<>(existingNames);

        for (int i = 0; i < incomingChildren.size(); i++) {
            BaseDocument child = incomingChildren.get(i);
            child.set("parent", doc.getName());
            child.set("idx", i + 1); // Enforce UI row order

            if (child.getName() == null) {
                toInsert.add(child);
            } else {
                toUpdate.add(child);
                toDelete.remove(child.getName()); // It survived!
            }
        }

        // 3. Execute Batched SQL
        if (!toDelete.isEmpty()) executeBatchDelete(tableMeta.getDoctype(), toDelete);
        if (!toUpdate.isEmpty()) executeBatchUpdate(tableMeta.getDoctype(), toUpdate);
        if (!toInsert.isEmpty()) executeBatchInsert(tableMeta.getDoctype(), toInsert);
    }
    return doc;
}

```

---

## Interactive Architecture Explorer

To solidify how these updates work in practice, use the interactive explorer below. You can toggle between a Link relationship (to see how Lazy vs. Eager fetching alters the Java Object) and a Child Table relationship (to see the Delta Engine calculate SQL based on grid edits).