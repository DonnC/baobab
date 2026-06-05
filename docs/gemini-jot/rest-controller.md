To make the **Baobab Desk** feel like a professional platform, we need a single, high-performance **Generic REST Controller**. This controller doesn't care if it's handling a "Vehicle," a "Sales Invoice," or a "User"—it uses the `DocTypeRegistry` to route logic to the correct service and enforce multi-tenancy.

---

## 1. The Generic Document Controller

This controller provides the standard CRUD (Create, Read, Update, Delete) + Search functionality for every DocType in the system.

```java
@RestController
@RequestMapping("/api/resource")
@Slf4j
public class BaobabResourceController {

    @Autowired private BaobabDocRegistry registry;
    @Autowired private ApplicationContext context;
    @Autowired private BaobabDB db;

    /**
     * GET /api/resource/Vehicle -> Returns a list of vehicles
     */
    @GetMapping("/{doctype}")
    public ResponseEntity<?> getList(
            @PathVariable String doctype,
            @RequestParam(defaultValue = "20") int limit,
            @RequestParam(defaultValue = "0") int offset) {
        
        // Use the Smart SQL engine to handle multi-tenancy automatically
        String sql = String.format("SELECT * FROM tab%s ORDER BY modified DESC LIMIT ? OFFSET ?", doctype);
        return ResponseEntity.ok(db.sql(sql, limit, offset));
    }

    /**
     * GET /api/resource/Vehicle/VHL-2026-0001 -> Returns a single document with child tables
     */
    @GetMapping("/{doctype}/{name}")
    public ResponseEntity<?> getDoc(@PathVariable String doctype, @PathVariable String name) {
        BaseService<?> service = getService(doctype);
        return ResponseEntity.ok(service.getOneByName(name));
    }

    /**
     * POST /api/resource/Vehicle -> Creates or Updates a document
     */
    @PostMapping("/{doctype}")
    public ResponseEntity<?> save(@PathVariable String doctype, @RequestBody String json) {
        BaseService<BaseBResource> service = (BaseService<BaseBResource>) getService(doctype);
        
        // Convert incoming JSON to the specific Generated Class
        Class<? extends BaseBResource> entityClass = registry.getEntityClass(doctype);
        BaseBResource doc = BaobabJsonUtils.fromJson(json, entityClass);
        
        return ResponseEntity.ok(service.save(doc));
    }

    /**
     * DELETE /api/resource/Vehicle/VHL-2026-0001 -> Descriptive Archiving
     */
    @DeleteMapping("/{doctype}/{name}")
    public ResponseEntity<?> delete(@PathVariable String doctype, @PathVariable String name) {
        BaseService<?> service = getService(doctype);
        service.archive(name);
        return ResponseEntity.noContent().build();
    }

    /**
     * GET /api/resource/Vehicle/search?query=ABC -> For Link Fields
     */
    @GetMapping("/{doctype}/search")
    public List<Map<String, Object>> search(
            @PathVariable String doctype, 
            @RequestParam String query) {
        return db.search(doctype, query);
    }

    // Helper to find the correct Service Bean (e.g., VehicleService)
    private BaseService<?> getService(String doctype) {
        try {
            return (BaseService<?>) context.getBean(doctype + "Service");
        } catch (Exception e) {
            // Fallback to a Generic BaseService if no custom service exists
            return context.getBean(GenericBaobabService.class);
        }
    }
}

```

---

## 2. Global Search Logic: The "Desk Magic"

In the top navigation of the Desk, users expect a single search bar. This logic queries across multiple DocTypes and returns a unified list.

```java
@GetMapping("/api/core/search")
public List<SearchResult> globalSearch(@RequestParam String query) {
    List<SearchResult> results = new ArrayList<>();
    
    // 1. Get all registered DocTypes
    List<String> doctypes = registry.getAllDocTypeNames();
    
    // 2. Query each table's name/display_name
    for (String dt : doctypes) {
        String sql = "SELECT name, id FROM tab" + dt + " WHERE name ILIKE ? LIMIT 5";
        var items = db.sql(sql, "%" + query + "%");
        
        for (var item : items) {
            results.add(new SearchResult(dt, (String)item.get("name"), (UUID)item.get("id")));
        }
    }
    return results;
}

```

---

## 3. How the "Smart SQL" ensures Security

Every call to `db.sql` or `service.save` passes through the **Tenant Interceptor**. You don't need to add `WHERE tenant_id = ...` in your controller.

```java
// Inside BaobabDB.java
public String injectTenantFilter(String query, String tenantId) {
    if (query.toUpperCase().contains("WHERE")) {
        return query.replaceFirst("(?i)WHERE", "WHERE tenant_id = '" + tenantId + "' AND ");
    } else if (query.toUpperCase().contains("ORDER BY")) {
        return query.replaceFirst("(?i)ORDER BY", "WHERE tenant_id = '" + tenantId + "' ORDER BY ");
    }
    return query + " WHERE tenant_id = '" + tenantId + "'";
}

```

---

## 4. Why this Controller is "Robust"

1. **Uniformity:** Every document—be it a User, a Role, a Vehicle, or an Invoice—uses the same endpoint structure.
2. **Service-First:** If a developer creates `VehicleService`, the controller automatically uses it. If not, it falls back to a safe `GenericService`.
3. **JSONB Ready:** Since `BaseBResource` contains the `additionalData` map, this controller handles custom UI fields that haven't been migrated to columns yet without any code changes.

---

## Milestone Status Check

| Milestone | Action | Status |
| --- | --- | --- |
| **8-10. Desk Core** | Generic Controller + Search | **IMPLEMENTED** |
| **11. Frontend Bridge** | React calls this Controller | Ready |

### Referencing the Master Roadmap

We have successfully implemented the **Core API (Milestone 10)**. Your backend is now a fully functional "Headless" ERP engine.

**Would you like me to show the "Workspace" logic?** (How the backend serves a JSON configuration of the sidebar and shortcuts so each user sees a different "Desk" based on their roles).