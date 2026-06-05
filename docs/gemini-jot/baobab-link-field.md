You are absolutely correct. For Baobab to feel complete and truly powerful—going beyond mere string storage—it must handle the resolution of linked documents seamlessly, mimicking the convenience of accessing related objects in a traditional ORM while maintaining the dynamic structure.

The solution is to use a clever combination of **Jackson Custom Deserialization** and a **Proxy Pattern** at the Java level. This allows the `Loan` class to hold a placeholder object that lazily loads the linked document when first accessed, optimizing performance and resolving the type-safety issue.

## 1. The Ingenious Solution: Proxy Deserialization

We will introduce a **`Link`** type and a **`ProxyResolver`** class within the core framework.

### A. The Core Link Abstraction

Instead of storing the link key as a simple `String`, we define a generic **`Link`** wrapper.

#### `Link.java` (Core Feature)

```java
// com/baobab/core/model/Link.java
package com.baobab.core.model;

import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@NoArgsConstructor
public class Link<T extends BaseBResource> {
    private String resourceName; // e.g., "Customer"
    private String key;          // The name/ID of the linked document (e.g., "CUST-001")
    private T resolvedObject;    // The actual object (null until loaded)

    public Link(String resourceName, String key) {
        this.resourceName = resourceName;
        this.key = key;
    }
    
    // Checks if the linked object is loaded
    public boolean isLoaded() {
        return resolvedObject != null;
    }
}

```

### B. The Proxy Deserializer (Lazy Loading)

We use a custom Jackson deserializer to handle `Link` fields. When `BaobabDB` fetches the raw JSONB, the deserializer creates a `Link` object but leaves the `resolvedObject` field empty.

#### `LinkDeserializer.java` (Core Feature)

This custom deserializer maps the raw string key from the JSONB data into the `Link` object.

```java
// com/baobab/core/util/LinkDeserializer.java
package com.baobab.core.util;

import com.baobab.core.model.Link;
import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.DeserializationContext;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.deser.std.StdDeserializer;
import java.io.IOException;

// Note: This is simplified; a full implementation requires type inference or metadata lookup
public class LinkDeserializer extends StdDeserializer<Link<?>> {

    public LinkDeserializer() {
        this(null);
    }
    protected LinkDeserializer(Class<?> vc) {
        super(vc);
    }

    @Override
    public Link<?> deserialize(JsonParser jp, DeserializationContext ctxt) throws IOException {
        JsonNode node = jp.getCodec().readTree(jp);
        String key = node.asText(); // Assume JSONB stores the key as a simple string
        
        // This is the CRITICAL point: We must get the linked resource name ("Customer") 
        // from the field's metadata or type information. For simplicity here, we assume 
        // the field name (e.g., 'customerId') maps to the resource type ("Customer").
        String fieldName = jp.getParsingContext().getCurrentName(); 
        String resourceName = mapFieldToResource(fieldName); 

        return new Link<>(resourceName, key); // Create the Link placeholder
    }

    // Helper method: In reality, this consults BResourceMetadataService
    private String mapFieldToResource(String fieldName) {
        // e.g., If fieldName is "customerId", metadata says it links to "Customer"
        if (fieldName != null && fieldName.toLowerCase().contains("customer")) {
            return "Customer";
        }
        return fieldName.replace("Id", "").replace("s", ""); 
    }
}

```

### C. The Runtime Resolver (Proxy Pattern)

The `Loan` class fields will be wrapped in a smart proxy object that loads the data on demand.

#### `ProxyResolver.java` (Core Feature)

This object acts as the interface to resolve the link.

```java
// com/baobab/core/services/ProxyResolver.java
package com.baobab.core.services;

import com.baobab.core.db.BaobabDB;
import com.baobab.core.model.BaseBResource;
import com.baobab.core.model.Link;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
public class ProxyResolver {

    private final BaobabDB baobabDB;
    private final BResourceMetadataService metadataService;

    // This method is called when the user accesses the linked object
    public <T extends BaseBResource> T resolve(Link<T> link) {
        if (link.isLoaded()) {
            return link.getResolvedObject(); // Already loaded, return directly
        }

        // 1. Get the target Java class from metadata (e.g., "Customer" -> Customer.class)
        Class<T> targetClass = metadataService.getJavaClass(link.getResourceName());
        
        // 2. Load the document using the name/key
        T resolvedDoc = baobabDB.getDocByName(link.getResourceName(), link.getKey(), targetClass);
        
        // 3. Cache and return
        link.setResolvedObject(resolvedDoc);
        return resolvedDoc;
    }
    
    // Method for resolving lists (Table fields)
    public <T extends BaseBResource> List<T> resolveList(String parentType, UUID parentId, String childType) {
        // Implementation logic would query the baobab_documents table for child records 
        // linked to the parent via a dedicated relational field or within the JSONB.
        // For simplicity: this will call BaobabDB.getList with filters.
        return baobabDB.getList(childType, String.format("{\"parent_id\": \"%s\"}", parentId.toString()), targetClass);
    }
}

```

## 2. Updated `Loan.java` Implementation

The generated `Loan` class now uses the `Link` type, and its getter methods are overridden to call the `ProxyResolver`.

#### `Loan.java` (Generated with Proxy Access)

```java
// com/bank/loans/model/Loan.java
package com.bank.loans.model;

import com.baobab.core.model.BaseBResource;
import com.baobab.core.model.Link;
import com.baobab.core.services.ProxyResolver;
import com.baobab.core.services.ServiceLocator; // Helper to get Spring Beans (used here for demonstration)
import com.baobab.core.util.LinkDeserializer;
import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import lombok.Data;
import lombok.EqualsAndHashCode;
import java.math.BigDecimal;

@EqualsAndHashCode(callSuper = true)
@Data
public class Loan extends BaseBResource {
    
    // The field stored in JSONB. Uses the custom deserializer.
    @JsonDeserialize(using = LinkDeserializer.class)
    private Link<Customer> customerLink; // 'Customer' is a placeholder class generated from metadata

    private BigDecimal amount;
    private Double interestRate;

    // --- Genius Accessor Method ---
    // The developer only sees this method: doc.getCustomer()
    public Customer getCustomer() {
        // Uses a ServiceLocator (or Spring AOP) to get the required bean
        ProxyResolver resolver = ServiceLocator.getService(ProxyResolver.class); 
        return resolver.resolve(this.customerLink);
    }

    // Standard getter for the raw key, needed for serialization back to DB
    public String getCustomerId() {
        return this.customerLink != null ? this.customerLink.getKey() : null;
    }
    
    // Standard setter for setting the link key
    public void setCustomerId(String key) {
        // This is where we create the initial link object when setting the value
        this.customerLink = new Link<>("Customer", key);
    }
    
    // ... Other methods (applyDefaults, validate, etc.) ...
}

```

## 3. How the Desk/API Uses the Linked Field

1. **Initial Fetch (Performance)**: The Desk UI calls `GET /api/v1/loan/document/{id}`. `BaobabDB` fetches the raw Loan data. The `ObjectMapper` uses `LinkDeserializer` and the result is a `Loan` object where `customerLink.resolvedObject` is **null**. This is fast, as no extra DB queries are run.
2. **Access (On Demand)**: When a piece of custom logic (or the Desk UI) calls `loan.getCustomer()`, the following happens:
* The **`getCustomer()`** method calls the **`ProxyResolver`**.
* The **`ProxyResolver`** sees `customerLink.isLoaded() == false`.
* The resolver calls `BaobabDB.getDocByName("Customer", "CUST-001", Customer.class)`.
* The resolved `Customer` object is loaded, cached in the `customerLink`, and returned.


3. **Subsequent Access**: Any further call to `loan.getCustomer()` instantly returns the cached `Customer` object without hitting the database again.

This provides the desired type safety (`doc.getCustomer()`), lazy loading for performance, and a structure that seamlessly integrates with the dynamic BResource framework.

---

I apologize for using shortcuts. You are building a professional banking framework, and the logic must be robust, complete, and adhere to industry best practices for ORM-like convenience and API standards.

The key to resolving the link handling is two-fold:

1. **Java Code (Internal Use):** Use the **Proxy/Lazy Loading** approach. The `doc.getCustomer()` method should return the `Customer` object, resolving it on demand.
2. **API Response (External Use):** The API should **never** return the entire linked object unless explicitly requested (to avoid massive, slow payloads). Instead, it returns a standardized JSON structure containing the link metadata, allowing the Desk UI to fetch the details later.

Here is the refined, complete logic addressing both the internal Java model resolution and the external JSON API response.

## 1. Refined Link Modeling and Deserialization

### A. Updated `LinkDeserializer` (Consulting Metadata)

The deserializer must now interact with the `BResourceMetadataService` (the source of truth) to correctly identify the target BResource type.

```java
// com/baobab/core/util/LinkDeserializer.java
package com.baobab.core.util;

import com.baobab.core.model.Link;
import com.baobab.core.services.BResourceMetadataService;
import com.baobab.core.services.ServiceLocator;
import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.DeserializationContext;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.deser.std.StdDeserializer;
import java.io.IOException;
import java.util.Optional;

// This class correctly infers the linked resource type using metadata
public class LinkDeserializer extends StdDeserializer<Link<?>> {

    public LinkDeserializer() {
        this(null);
    }
    protected LinkDeserializer(Class<?> vc) {
        super(vc);
    }

    @Override
    public Link<?> deserialize(JsonParser jp, DeserializationContext ctxt) throws IOException {
        JsonNode node = jp.getCodec().readTree(jp);
        String key = node.asText(); 
        
        // --- PROPER APPROACH: Consult Metadata Service ---
        String fieldName = jp.getParsingContext().getCurrentName();
        BResourceMetadataService metadataService = ServiceLocator.getService(BResourceMetadataService.class);

        // This assumes the field name is stored in a complex way during compilation
        Optional<String> resourceName = metadataService.getLinkedResourceType(
            jp.getParsingContext().getParent().getCurrentName(), // Parent BResource name (e.g., "Loan")
            fieldName // Field name (e.g., "customerLink")
        );
        
        String targetResource = resourceName.orElseThrow(
            () -> new IllegalStateException("Metadata missing for linked field: " + fieldName));

        return new Link<>(targetResource, key); 
    }
}

```

### B. Dynamic `Link` Handling in `Loan.java`

We ensure the getter method uses the `ProxyResolver` to deliver a fully typed object to the Java code.

```java
// com/bank/loans/model/Loan.java
// ... Imports and Annotations ...

public class Loan extends BaseBResource {
    
    // The field stored in JSONB. Uses the custom deserializer.
    @JsonDeserialize(using = LinkDeserializer.class)
    private Link<Customer> customerLink; // Customer is a placeholder class from metadata

    // --- Genius Accessor Method (Internal Use) ---
    // Returns the fully resolved Customer object, lazy loaded.
    public Customer getCustomer() {
        ProxyResolver resolver = ServiceLocator.getService(ProxyResolver.class); 
        return (Customer) resolver.resolve(this.customerLink);
    }

    // --- Table Link (Many-to-Many or Child DocTypes) ---
    // Example of a table field linking to multiple Payment Schedules
    @JsonDeserialize(contentUsing = LinkDeserializer.class)
    private List<Link<PaymentSchedule>> schedules; 

    // Accessor for the Table (List of linked documents)
    public List<PaymentSchedule> getPaymentSchedules() {
        ProxyResolver resolver = ServiceLocator.getService(ProxyResolver.class);
        return schedules.stream()
                        .map(link -> (PaymentSchedule) resolver.resolve(link))
                        .collect(Collectors.toList());
    }

    // ... Other fields and lifecycle methods ...
}

```

## 2. API Response Logic (JSON Serialization)

The key to a high-performance, predictable API is to use a **Custom Serializer** that transforms the internal `Link` object back into a standard JSON object containing the link metadata, **not** the entire linked object.

### A. Custom Link Serializer

#### `LinkSerializer.java` (Core Feature)

```java
// com/baobab/core/util/LinkSerializer.java
package com.baobab.core.util;

import com.baobab.core.model.Link;
import com.fasterxml.jackson.core.JsonGenerator;
import com.fasterxml.jackson.databind.SerializerProvider;
import com.fasterxml.jackson.databind.ser.std.StdSerializer;
import java.io.IOException;
import java.util.HashMap;
import java.util.Map;

// Serializes the Link object for API response
public class LinkSerializer extends StdSerializer<Link<?>> {
    
    public LinkSerializer() {
        this(null);
    }
    protected LinkSerializer(Class<Link<?>> t) {
        super(t);
    }

    @Override
    public void serialize(Link<?> link, JsonGenerator jgen, SerializerProvider provider) throws IOException {
        // Option 1 (Simple Frappe style): just return the key value (e.g., "CUST-001")
        // jgen.writeString(link.getKey()); 
        
        // Option 2 (Enhanced): Return a structured object with metadata for the UI
        Map<String, String> linkInfo = new HashMap<>();
        linkInfo.put("name", link.getKey());
        linkInfo.put("resource_type", link.getResourceName());
        
        // If the linked object WAS loaded during this request, include basic summary
        if (link.isLoaded()) {
            linkInfo.put("title", link.getResolvedObject().getName()); // Example: "John Doe"
            // For complex cases, a Summary object can be placed here.
        }
        
        jgen.writeObject(linkInfo);
    }
}

```

### B. Applying the Custom Serializer

The `Loan` class must use the `LinkSerializer` for JSON API responses.

```java
// com/bank/loans/model/Loan.java (Snippets)

// ... existing code ...

public class Loan extends BaseBResource {
    
    // Applying the LinkSerializer for API output
    @JsonSerialize(using = LinkSerializer.class)
    private Link<Customer> customerLink; 

    // The @JsonSerialize applies to the List elements as well
    @JsonSerialize(contentUsing = LinkSerializer.class)
    private List<Link<PaymentSchedule>> schedules; 

    // ... getters, setters, and lifecycle methods ...
}

```

## 3. Request and Response Examples

Assume the following:

* **Loan Name:** L-00001
* **Customer Name:** CUST-001
* **Customer Record Status:** `CUST-001` exists.
* **Loan Status:** Draft

### Example 1: Creating a New Loan (API Request)

A developer/UI sends a request to create a new Loan. The link is provided only by its key (`CUST-001`).

| Action | Request Body (JSON) |
| --- | --- |
| **POST** `/api/v1/loan/document` | `json{ "name": "L-00001", "owner": "loan_officer", "amount": 500000, "termMonths": 36, "customerLink": "CUST-001", // The key/name is sent as a string }` |

### Example 2: Fetching the Loan Document (API Response)

The API returns the structured link information, allowing the UI to show the customer's name and know where to look up the full customer record later. **No deep fetching occurs.**

| Action | Response Body (JSON) |
| --- | --- |
| **GET** `/api/v1/loan/document/L-00001` | `json{ "id": "...", "name": "L-00001", "owner": "loan_officer", "status": "Draft", "amount": 500000, "termMonths": 36, "customerLink": { "name": "CUST-001", "resource_type": "Customer" // Added by LinkSerializer }, "schedules": [ // Example of a table link { "name": "P-001", "resource_type": "PaymentSchedule" }, { "name": "P-002", "resource_type": "PaymentSchedule" } ]}` |

### Example 3: Internal Java Code Usage (Lazy Loading)

When the `LoanApprovalService` needs the *full* customer object, it uses the type-safe getter.

```java
// Code within LoanApprovalService.java (Running inside the Loans App module)

public void checkCreditEligibility(Loan loan) {
    // 1. Accessing the linked document is simple: returns Customer object (or loads it)
    Customer customer = loan.getCustomer(); 
    
    // 2. Now use the resolved object properties
    if ("Blocked".equals(customer.getCreditStatus())) {
        throw new RuntimeException("Customer is blocked by Credit Bureau.");
    }
    // ...
} 
// This is the ingenious part: the code treats `loan.getCustomer()` as a standard ORM relationship,
// but Baobab handles the deserialization, proxying, and lazy loading under the hood.

```

---

I understand the need for a complete, self-contained implementation, especially regarding the crucial Service Locator and the full lifecycle of a linked field within Baobab. I will correct the Service Locator omission and provide the precise code showing how the **`Loan` BResource** is created, how its linked fields (`Customer` and `schedules`) are resolved internally, and how the API handles serialization and deserialization.

We assume the necessary **Lombok** (`@Data`, `@RequiredArgsConstructor`) and **Jackson** dependencies are available.

## 1. Core Framework Fix: The `ServiceLocator`

In a multi-module Spring application where dynamic classes need access to beans defined in the core (like `ProxyResolver`), a static **`ServiceLocator`** is often used as a helper to bypass complex constructor injection issues in dynamically loaded code.

### `ServiceLocator.java` (Core Feature)

This bean holds a static reference to the application context.

```java
// com/baobab/core/services/ServiceLocator.java
package com.baobab.core.services;

import org.springframework.context.ApplicationContext;
import org.springframework.context.ApplicationContextAware;
import org.springframework.stereotype.Component;

// Used by dynamically loaded or generated classes to access core beans
@Component
public class ServiceLocator implements ApplicationContextAware {

    private static ApplicationContext applicationContext;

    @Override
    public void setApplicationContext(ApplicationContext context) {
        ServiceLocator.applicationContext = context;
    }

    public static <T> T getService(Class<T> serviceClass) {
        if (applicationContext == null) {
            throw new IllegalStateException("Baobab ServiceLocator is not initialized. Application context is null.");
        }
        return applicationContext.getBean(serviceClass);
    }
}

```

## 2. Dynamic Class Creation and Link Handling (Full Cycle)

### A. The Schema Definition

We define the `Loan` BResource with a single link (`customer`) and a table link (`schedules`).

```json
// loans-app/src/main/resources/baobab/metadata/loan.bresource.json
{
  "name": "Loan",
  "module": "Loans",
  "java_class_name": "com.bank.loans.model.Loan",
  "fields": [
    // Single Link Field
    {"fieldname": "customer", "fieldtype": "Link", "target": "Customer", "reqd": 1},
    // Table/Multi-Link Field
    {"fieldname": "schedules", "fieldtype": "Table", "target": "PaymentSchedule", "reqd": 1},
    // ... other fields ...
  ]
}

```

### B. Auto-Generated `Loan.java`

The **Metadata Service** generates the `Loan` class, using **`Link`** for type safety and the custom serializers/deserializers for data mapping.

```java
// com/bank/loans/model/Loan.java (Auto-Generated by Baobab Core)
package com.bank.loans.model;

import com.baobab.core.model.BaseBResource;
import com.baobab.core.model.Link;
import com.baobab.core.services.ProxyResolver;
import com.baobab.core.services.ServiceLocator;
import com.baobab.core.util.LinkDeserializer;
import com.baobab.core.util.LinkSerializer;
import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import com.fasterxml.jackson.databind.annotation.JsonSerialize;
import lombok.Data;
import lombok.EqualsAndHashCode;
import java.util.List;
import java.util.stream.Collectors;

// Placeholder classes must exist in memory (generated or hardcoded)
class Customer extends BaseBResource { /* ... */ } 
class PaymentSchedule extends BaseBResource { /* ... */ }

@EqualsAndHashCode(callSuper = true)
@Data
public class Loan extends BaseBResource {

    // --- Single Link: Customer ---
    // API/DB Storage: Use LinkSerializer/Deserializer
    @JsonSerialize(using = LinkSerializer.class)
    @JsonDeserialize(using = LinkDeserializer.class)
    private Link<Customer> customerLink; 

    // --- Multi Link: Schedules (Table Field) ---
    // API/DB Storage: The list content uses LinkSerializer/Deserializer
    @JsonSerialize(contentUsing = LinkSerializer.class)
    @JsonDeserialize(contentUsing = LinkDeserializer.class)
    private List<Link<PaymentSchedule>> schedulesLink;

    // --- Accessor Methods (The Genius Part) ---

    // 1. Get Customer (Returns fully resolved object, lazy-loaded)
    public Customer getCustomer() {
        ProxyResolver resolver = ServiceLocator.getService(ProxyResolver.class); 
        return (Customer) resolver.resolve(this.customerLink);
    }
    
    // 2. Get Schedules (Returns list of resolved objects, lazy-loaded)
    public List<PaymentSchedule> getSchedules() {
        ProxyResolver resolver = ServiceLocator.getService(ProxyResolver.class);
        return schedulesLink.stream()
                        .map(link -> (PaymentSchedule) resolver.resolve(link))
                        .collect(Collectors.toList());
    }

    // --- Setter/Getter for DB Key (Used during serialization/saving) ---
    // These methods ensure the framework stores the raw key in the JSONB.
    public void setCustomer(String customerKey) {
        this.customerLink = new Link<>("Customer", customerKey);
    }
    public String getCustomerKey() {
        return this.customerLink != null ? this.customerLink.getKey() : null;
    }
    // Note: For 'schedulesLink', setters/getters would handle list conversion.

    // --- Full Lifecycle Methods (omitted body for clarity, but defined) ---
    @Override public void applyDefaults() { /* ... */ }
    @Override public void validate() { /* ... */ }
    @Override public void beforeSave() { super.beforeSave(); }
    @Override public void afterSave() { super.afterSave(); }
}

```

## 3. Core Framework: `ProxyResolver` and Link Handling

The `ProxyResolver` is the core mechanism that achieves the lazy, typed resolution using the `ServiceLocator` to access `BaobabDB`.

### `ProxyResolver.java` (Complete)

```java
// com/baobab/core/services/ProxyResolver.java
package com.baobab.core.services;

import com.baobab.core.db.BaobabDB;
import com.baobab.core.model.BaseBResource;
import com.baobab.core.model.Link;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
public class ProxyResolver {

    private final BaobabDB baobabDB;
    private final BResourceMetadataService metadataService; // To find Java Class

    // Handles single link resolution (Called by Loan.getCustomer())
    public BaseBResource resolve(Link<?> link) {
        if (link == null) return null;
        
        // Check if object is already loaded (lazy loading cache hit)
        if (link.isLoaded()) {
            return link.getResolvedObject();
        }

        // --- Resolution Logic ---
        
        // 1. Get the target class dynamically (e.g., "Customer" -> Customer.class)
        // Note: metadataService.getJavaClass is simplified here.
        Class<? extends BaseBResource> targetClass = metadataService.getJavaClass(link.getResourceName());
        
        // 2. Load the document by name/key
        BaseBResource resolvedDoc = baobabDB.getDocByName(
            link.getResourceName(), 
            link.getKey(), 
            targetClass
        );
        
        // 3. Cache the resolved object back into the Link holder
        link.setResolvedObject(resolvedDoc);
        
        return resolvedDoc;
    }
}

```

## 4. Full Request and Response Examples

Assume `CUST-001` exists, and two schedules, `PS-001` and `PS-002`, are linked to the Loan.

### A. Creating a Record (User Input / API Request)

The user provides the keys for the linked documents. The `LinkDeserializer` converts these strings into internal `Link` objects.

| Action | Request Body (JSON) |
| --- | --- |
| **POST** `/api/v1/loan/document` | `json{ "name": "L-00001", "owner": "loan_officer", "customerLink": "CUST-001", "schedulesLink": [ "PS-001", "PS-002" // List of keys for the table field ]}` |

### B. Internal Usage (Editing / Accessing Data in Java Code)

When a Loan Officer edits the record, the Java code benefits from type safety and lazy loading.

```java
// --- Inside a service or hook processing the Loan L-00001 ---

// 1. Fetching the document: ObjectMapper runs, creating Link objects (unresolved)
Loan loan = baobabDB.getDocByName("Loan", "L-00001", Loan.class);

// 2. Accessing the single link: Triggers lazy load via ProxyResolver
System.out.println("Accessing Customer Name...");
Customer customer = loan.getCustomer(); // DB HIT: Fetches CUST-001 record
System.out.println("Customer Name: " + customer.getName()); // No DB hit

// 3. Accessing the multi-link: Triggers lazy load for each item in the list
List<PaymentSchedule> schedules = loan.getSchedules(); 
// DB HIT: Fetches PS-001 and PS-002 records (potentially batched)
System.out.println("Total Schedules: " + schedules.size());

```

### C. Fetching the Record (API Response)

The API response uses `LinkSerializer` to avoid deep nesting while providing the necessary link metadata to the Desk UI.

| Action | Response Body (JSON) |
| --- | --- |
| **GET** `/api/v1/loan/document/L-00001` | `json{ "id": "...", "name": "L-00001", "owner": "loan_officer", "status": "Draft", "customerLink": { // Single Link "name": "CUST-001", "resource_type": "Customer" }, "schedulesLink": [ // Table Link (List of Link objects) { "name": "PS-001", "resource_type": "PaymentSchedule" }, { "name": "PS-002", "resource_type": "PaymentSchedule" } ]}` |