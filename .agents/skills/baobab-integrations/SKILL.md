---
name: baobab-integrations
description: Connect Baobab to other systems. Use when calling an external API from a hook or service, exposing APIs to external clients, using machine clients, building imports, wrapping a shared integration in an app, connecting two sites, adding a persistence adapter, or presenting another system's data as a virtual document.
---

# Baobab integrations

## Choose the shape

| Workload | Prefer | Why |
| --- | --- | --- |
| Customer self-service | Customer-scoped summary and command endpoints | Ownership is checked per operation |
| Approvals | A transactional command using services | Validates the transition, with hooks and history |
| Dashboards | Authorized aggregate queries | Count in the database, not the browser |
| Bulk imports | Bounded jobs with validation, idempotency and per-row results | Large uploads must not exhaust request threads |
| Third-party systems | One machine client per system, versioned APIs | Attribute and revoke each independently |
| Sensitive documents | Restricted services plus protected file storage | Retention, encryption and audit are separate needs |

The generic REST API is an entry point, not a business API. Commands, jobs and these controls are what your app builds on Baobab's services.

## Which system owns the data?

| Pattern | Source of truth | Baobab stores rows | Use when |
| --- | --- | --- | --- |
| Enrich a document | Baobab | Yes | Another system supplies lookups or checks |
| Virtual document | The other system | No | The other system owns the records |

Make enrichment the default.

## Enrich a document

```java
@Component
public class CustomerDocumentListener implements BaobabDocumentListener<Customer> {

    private final CoreCustomerClient coreCustomers;

    public CustomerDocumentListener(CoreCustomerClient coreCustomers) {
        this.coreCustomers = coreCustomers;
    }

    @Override
    public void onBeforeValidate(HookContext context) {
        Customer customer = context.doc(Customer.class);
        var record = coreCustomers.find(customer.getCustomerNumber())
                .orElseThrow(() -> new BaobabValidationException("Unknown customer number."));
        customer.setFullName(record.fullName());
    }
}
```

A synchronous call runs inside the save, holding a request thread and a database transaction:

- Build clients from the injected `RestClient.Builder`, which has timeouts (5 s connect, 30 s read).
- Put `@Retryable` on calls that are safe to repeat and `@ConcurrencyLimit` on slow ones (`org.springframework.resilience.annotation`); they work when called from another bean.
- When a user or record supplies the URL, use `HttpClientSettings.withInetAddressFilter(InetAddressFilter.externalAddresses())` and follow no redirects.
- Decide whether an outage blocks the save or is retried separately.
- A rollback cannot undo a call that reached the other system.

## Integration requests

`Baobab.integrationRequests()` keeps one call to or from another system as an Integration Request record. It is a plain
record: saving one sends, waits for and retries nothing.

- `save(IntegrationRequest.outbound(service, action).about(record).endpoint("POST /v1/x").externalId(id).parent(name).request(body))`;
  `inbound(...)` for webhooks. Returns the record, named `IR-YYYYMMDD-######` (a new sequence each day), status Pending unless `.status(...)` says otherwise.
- `update(name, status, httpStatus, response, error)`: null leaves a value as it was. Statuses: Pending, Completed, Failed, Cancelled.
- `get(name)`, `byExternalId(service, id)`, `find(Map.of("status", "Failed"), after, size)`: a cursor page, newest first, on
  `service_name`, `action`, `direction`, `status`, `external_id`, `reference_type`, `reference_id`, `parent_request`.
- Bodies are text or JSON, capped at 256 KB (error 16 KB), shortened past that with `truncated` set. The endpoint's query
  string is dropped. Leave secrets out of bodies.
- Read-only in Desk and the generic document API. REST: `POST /api/integration-requests` (Create), `PATCH /{name}`
  (Write), `GET /{name}` and `GET ?service=&status=&external_id=&after=&size=` (Read, record limits applied; lists omit bodies).
- Retention is the app's policy, with a scheduled job. See `docs/build/integrations.mdx`.

## Reliable delivery

Hooks do not guarantee delivery. For it, build a durable outbox: in the same transaction, save a document describing the message; a scheduled job sends pending ones, marks them, and retries. Consumers must be idempotent. Decide whether a downstream failure blocks the business action or becomes a separately retried operation.

## Virtual documents

Normal definition, routes, permissions and Desk forms, but reads and writes go to an adapter you write.

```json
{
  "resource_name": "PartnerOrder",
  "resource_label": "Partner Order",
  "module": "partner-integration",
  "table_name": "tabPartnerOrder",
  "tenant_scoped": true,
  "virtual_document": true,
  "persistence_adapter": "partner-order-api",
  "fields": [
    { "field_id": "order-number", "fieldname": "order_number", "label": "Order Number",
      "fieldtype": "data", "storage": "physical", "in_list_view": true },
    { "field_id": "order-status", "fieldname": "status", "label": "Status",
      "fieldtype": "select", "storage": "physical", "in_list_view": true }
  ]
}
```

Implement `DocumentPersistenceAdapter` as a component. `key()` must match `persistence_adapter`.

```java
@Component
public class PartnerOrderApiAdapter implements DocumentPersistenceAdapter {

    private final RestClient api;

    public PartnerOrderApiAdapter(RestClient.Builder builder) {
        this.api = builder.baseUrl("https://partner.example.org/api").build();
    }

    @Override public String key() { return "partner-order-api"; }

    @Override
    public <T extends BaobabDocument> Optional<T> getDocument(BResourceDefinition definition, Class<T> type, String name) {
        return Optional.ofNullable(api.get().uri("/orders/{name}", name).retrieve().body(type));
    }

    @Override
    public <T extends BaobabDocument> List<T> getList(BResourceDefinition definition, Class<T> type,
                                                      List<FilterCriterion> filters, int limit, int offset) {
        // Translate the filters you support; reject the rest clearly.
        PartnerOrder[] orders = api.get()
                .uri(uri -> uri.path("/orders").queryParam("limit", limit).queryParam("offset", offset).build())
                .retrieve().body(PartnerOrder[].class);
        return Arrays.stream(orders).map(type::cast).toList();
    }

    @Override
    public <T extends BaobabDocument> T save(BResourceDefinition definition, Class<T> type, T document) {
        return api.post().uri("/orders").body(document).retrieve().body(type);
    }

    @Override
    public <T extends BaobabDocument> Optional<T> findById(BResourceDefinition definition, Class<T> type, UUID id) {
        return Optional.empty();
    }

    @Override
    public void delete(BResourceDefinition definition, Class<? extends BaobabDocument> type, String name) {
        api.delete().uri("/orders/{name}", name).retrieve().toBodilessEntity();
    }
}
```

The same seam works for another SQL database (a separate `DataSource`), gRPC or a messaging facade.

Permissions run first, then the adapter. Hooks still run around save and delete. A missing adapter fails with a configuration error rather than falling back to Baobab's database. Virtual documents have no table and skip schema sync.

Responsibilities:

- **Filtering and paging:** push down what the system supports; refuse the rest rather than returning a partial list.
- **Names:** return the other system's identifier as `name`.
- **History:** only changes through the adapter are seen.
- **Child tables and files:** keep read-only, or store in Baobab beside the external header.
- **Tenancy:** the adapter must keep tenant meaning. Read `TenantContext`.

## External clients

Give each integration its own `User` with a machine client and narrow roles (`baobab-security`). Then:

- Version a changed endpoint with `@GetMapping(version = "2")`. Callers send `X-Baobab-Api-Version`; without it they get version 1.
- Bound request sizes and paginate reads.
- Define timeouts and retries.
- Send `Idempotency-Key` on any POST/PUT/PATCH/DELETE a retry could repeat: the same person and key within `baobab.api.idempotency-hours` (24) gets the first answer with `Idempotency-Replayed: true`, on any server; another request with that key is 422 BB-35, a repeat while the first runs is 409 BB-36. 5xx answers are not kept. In Java, `Baobab.idempotent(name, ttl).run(key, Type.class, work)` does work once for a key (charges, outbound orders).
- Send `version` on updates to detect conflicts.
- Large imports use a job with per-row outcomes, not one huge HTTP transaction.

Never give a frontend a machine-client secret.

## Site to site

Sites share nothing. One site calls another's REST API with a machine client that site issued, so each site's permissions decide what the other sees. Treat it like any external system: timeouts, retries, stored URLs and secrets in configuration.

## Shared integrations

Wrap a shared integration, such as a core-system lookup or a messaging gateway, in its own app with a small service API. Others declare a dependency and inject it. See `baobab-apps`.

Expose settings with Spring `@ConfigurationProperties`, and put values in `production.properties`, not in the release. Restart after changing them.

## Existing services

Do not move every service into Baobab, or let services edit its database directly. Preserve service ownership and stable contracts. For a read-only dashboard, an authorized aggregate can avoid hydration. For a business write, use the lifecycle unless you deliberately own what it skips.

## Assistant tools, knowledge and providers

The Desk assistant runs as the signed-in user. Full guide: `docs/build/assistant.mdx`.

- **Knowledge:** markdown with `title`/`description` front matter under `src/main/resources/baobab/knowledge/<app-id>/` is found automatically. Write it for a reader who asks "how do I…": one topic per heading, because search returns sections.
- **Tools:** a `@BaobabAiTools` bean with Spring AI `@Tool` methods; `requiresConfirmation = true` asks the user first; mark a tool that returns record data `@BaobabAiReadsRecords("Read …")` so it asks like a record read, honours "allow for this chat" and is audited. Implement `com.baobab.core.ai.BaobabAiTool` to word the question or limit who gets the tool: return `BaobabAiApproval.read(...)` or `write(...)` from `approval` for anything that touches records, so the user is asked first. Use the document APIs, not raw SQL, so permissions and field rules apply. Keep results small; never return secrets. A tool with neither `@BaobabAiReadsRecords` nor `@BaobabAiNoRecords` (and a `BaobabAiTool` keeping the default `approval`) is treated as reading records: asked and audited. App tool results are always scanned for planted instructions. Tools reading with SQL or own services must check access themselves.
- **Agents:** a Spring bean implementing `BaobabAiAgent` (id, label, guidance, `tools()`: the tool names it may use, nothing else, so later tools never widen it; or override `offers(tool)`; `available(context)`), or a `BaobabAiAgentCatalog` for agents stored as records. Only the default `assistant` offers every tool. `GET /api/ai/agents/{agent}/tools` lists an agent's effective tools for the caller.
- **Chat privacy and usage:** the chat shows where questions go (`processing`: `network` or `outside` in `GET /api/ai/status`), the types allowed for the chat with revoke (`DELETE /api/ai/conversations/{id}/allowed-reads/{type}`; the conversation response lists `allowed_reads`), and the last answer's tokens. Streaming holds back 400 characters so a reply repeating the instructions is stopped before it reaches the browser. Each step's message stores `usage` (provider, model, `answered_by`, input/output/cached tokens, reported); a stopped step keeps its estimate. A conversation reads its newest 200 messages (`earlier`/`before`, `?before=` for the previous page); usage totals are SQL aggregates.
- **The model in your own code:** `Baobab.ai().client()` is Spring AI's `ChatClient` on the workspace's model, within its limits. Check `Baobab.ai().available()` first. Tools given to it run without asking. Its tokens count on the same shared daily and monthly counters as the chat (checked before the call, added after); the chat additionally reserves each step, stops on **Stop** or a closed connection, keeps approved batches within Max tool calls and stops starting steps after 10 minutes. It has no approval cards or guardrails of its own: tools you attach run without asking. Don't keep the client; it carries the current user. MCP: no cards; changes and SQL refused unless `baobab.ai.mcp.allow-changes`, then the client asks; `asked_by_client` is unverified; tokens not counted. See "What each way of using the model guarantees" in `docs/build/assistant.mdx`.
- **Providers:** a Spring bean implementing `BaobabAiProvider` that returns a Spring AI `ChatModel`. Its `id` appears in AI Settings. Never log the key or message content.
- **Other AI clients:** `spring.ai.mcp.server.enabled=true` offers the tools at `/mcp` to signed-in callers; changes and SQL need `baobab.ai.mcp.allow-changes`.
- **Methods:** the assistant runs only `@BaobabMethod(assistant = true)` methods. Mark only methods that change that record and nothing outside Baobab.
- **Outside systems:** code that calls payments, banking, vendors, email or SMS calls `BaobabAiExecution.refuse("…")` first, so a chat can never trigger it.
- The assistant never changes core documents or system fields; do not add tools that bypass this.
- Do not add generic REST endpoints that let the assistant bypass approvals. Data access goes through tools.
