# External Persistence and App Dependencies

This page covers two practical questions:

1. how to build a Baobab document whose source of truth lives outside Baobab
2. how a custom app can bring its own Java dependencies

## 1. A document backed by another microservice or database

Baobab supports two integration styles.

### Option A: Baobab-owned document with remote enrichment

Use this when:

- Baobab should still own the record
- Baobab should keep its own rows, versioning, permissions, and relations
- another service only supplies extra data or validations

Typical examples:

- a `Project` that fetches billing status from another service
- a `Customer` that verifies an external CRM id before save
- a `Loan` that displays remote scoring details on demand

In this model:

- the document persists in Baobab's own database
- your app service or hook calls the remote system
- only the extra integration logic is external

This is the simpler model and should be the default unless the external system is the true system of record.

### Option B: Adapter-backed virtual document

Use this when:

- the real source of truth is a different service or database
- Baobab should expose that resource as a normal document contract
- reads and writes should be delegated outside Baobab

This is the current Baobab v1 pattern for:

- a document powered by another SQL database
- a document powered by another microservice over REST
- a document that should appear in desk APIs without storing canonical rows in Baobab

The core seam is `DocumentPersistenceAdapter`.

Relevant runtime contracts:

- [DocumentPersistenceAdapter.java](C:\Users\DEVELOPER\Documents\Personal\Personal\Projects\baobab\baobab-core\src\main\java\com\baobab\core\persistence\DocumentPersistenceAdapter.java)
- [DocumentPersistenceAdapterRegistry.java](C:\Users\DEVELOPER\Documents\Personal\Personal\Projects\baobab\baobab-core\src\main\java\com\baobab\core\persistence\DocumentPersistenceAdapterRegistry.java)
- [DocumentService.java](C:\Users\DEVELOPER\Documents\Personal\Personal\Projects\baobab\baobab-core\src\main\java\com\baobab\core\service\DocumentService.java)

## 2. The document definition you need

For an externally-backed document, the important metadata flags are:

- `virtual_document: true`
- `persistence_adapter: "<your-adapter-key>"`

That tells Baobab:

- do not fall back to the framework JDBC adapter
- require a named adapter at runtime
- route list, read, save, and delete through that adapter

At authoring/runtime-contract level, Baobab already carries:

- `virtual_document`
- `persistence_adapter`

through the authoring contract factory.

## 3. Example: external `PartnerOrder` document

Imagine another microservice owns orders in another database and exposes:

- `GET /orders`
- `GET /orders/{name}`
- `POST /orders`
- `DELETE /orders/{name}`

You can define `PartnerOrder` in your app metadata and mark it virtual.

Example metadata shape:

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
    {
      "field_id": "partner-order-number",
      "fieldname": "order_number",
      "label": "Order Number",
      "fieldtype": "Data",
      "storage": "physical",
      "indexed": true,
      "in_list_view": true
    },
    {
      "field_id": "partner-order-status",
      "fieldname": "status",
      "label": "Status",
      "fieldtype": "Select",
      "storage": "physical",
      "in_list_view": true
    },
    {
      "field_id": "partner-order-total",
      "fieldname": "total",
      "label": "Total",
      "fieldtype": "Float",
      "storage": "physical"
    }
  ]
}
```

Important note:

- `table_name` still exists as part of the document contract shape
- but when `virtual_document` is true, your adapter becomes the actual persistence path

## 4. Implementing the adapter

Create a Spring bean inside your custom app package that implements `DocumentPersistenceAdapter`.

Example shape:

```java
package com.baobab.partner.persistence;

import com.baobab.core.document.BaobabDocument;
import com.baobab.core.metadata.BResourceDefinition;
import com.baobab.core.persistence.DocumentPersistenceAdapter;
import com.baobab.core.persistence.FilterCriterion;
import com.baobab.partner.document.PartnerOrder;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Component
public class PartnerOrderApiAdapter implements DocumentPersistenceAdapter {

    private final RestClient restClient;

    public PartnerOrderApiAdapter(RestClient.Builder restClientBuilder) {
        this.restClient = restClientBuilder
                .baseUrl("https://partner.example.com/api")
                .build();
    }

    @Override
    public String key() {
        return "partner-order-api";
    }

    @Override
    public <T extends BaobabDocument> T save(BResourceDefinition definition, Class<T> documentClass, T document) {
        PartnerOrder payload = (PartnerOrder) document;
        PartnerOrder saved = restClient.post()
                .uri("/orders")
                .body(payload)
                .retrieve()
                .body(PartnerOrder.class);
        return documentClass.cast(saved);
    }

    @Override
    public <T extends BaobabDocument> Optional<T> getDocument(
            BResourceDefinition definition,
            Class<T> documentClass,
            String name) {
        PartnerOrder loaded = restClient.get()
                .uri("/orders/{name}", name)
                .retrieve()
                .body(PartnerOrder.class);
        return Optional.ofNullable(loaded).map(documentClass::cast);
    }

    @Override
    public <T extends BaobabDocument> Optional<T> findById(
            BResourceDefinition definition,
            Class<T> documentClass,
            UUID id) {
        return Optional.empty();
    }

    @Override
    public <T extends BaobabDocument> List<T> getList(
            BResourceDefinition definition,
            Class<T> documentClass,
            List<FilterCriterion> filters,
            int limit,
            int offset) {
        PartnerOrderListResponse response = restClient.get()
                .uri(uriBuilder -> uriBuilder
                        .path("/orders")
                        .queryParam("limit", limit)
                        .queryParam("offset", offset)
                        .build())
                .retrieve()
                .body(PartnerOrderListResponse.class);

        return response.items().stream()
                .map(documentClass::cast)
                .toList();
    }

    @Override
    public void delete(BResourceDefinition definition, Class<? extends BaobabDocument> documentClass, String name) {
        restClient.delete()
                .uri("/orders/{name}", name)
                .retrieve()
                .toBodilessEntity();
    }
}
```

## 5. How Baobab uses that adapter

At runtime:

1. the request reaches the normal Baobab document API
2. Baobab resolves the document definition
3. `DocumentService` checks:
   - document override adapter key
   - service-level adapter key
   - definition-level `persistence_adapter`
4. Baobab resolves the adapter from `DocumentPersistenceAdapterRegistry`
5. if the document is virtual and no adapter is found, Baobab throws a configuration exception
6. if the adapter exists, all CRUD/list calls flow through the adapter

This means you still get:

- the normal document route shape
- document-level security checks before data access
- the same desk/runtime contract

But the actual persistence is yours to implement.

## 6. Another database vs another REST service

The same adapter pattern works for both.

### If the source is another SQL database

Your adapter can:

- use another `DataSource`
- use `JdbcTemplate`
- use JPA if you really want it
- map rows back into a Baobab document class

### If the source is another microservice

Your adapter can:

- call REST
- call gRPC through a client
- call a messaging facade and wait for a result

Baobab does not care which transport you use.
It only cares that your adapter fulfills the document contract.

## 7. What to keep in mind

### Filtering and pagination

`getList(...)` receives:

- `filters`
- `limit`
- `offset`

Your adapter is responsible for deciding how much of that can be pushed down into the external system.

If the remote system cannot support Baobab's filters directly, you may need to:

- support a safe subset
- transform filters into remote query params
- reject unsupported filters clearly

### Naming

If the external system owns the identity, let the external system return the final `name`.

If Baobab should generate the name before calling out, keep the document non-virtual or explicitly coordinate naming in your save flow.

### Versioning and audit

If the canonical write happens outside Baobab, automatic version diffs may not always reflect the full remote change history unless your adapter returns enough before/after state for Baobab's normal lifecycle.

Recommended approach:

- use Baobab versioning when Baobab is still the writer of record
- use custom `Version` or `Comment` entries when you need to mirror remote change events

### Child tables, files, and signatures

If the external system owns them too, your adapter must decide how to represent them.

The cleanest options are usually:

- keep those fields read-only in Baobab
- or persist them in Baobab while the header document remains externally-backed

### Security

Baobab permissions are checked before the adapter is invoked.

That means a user can still be denied by:

- module access
- document access
- read/write/create/delete rules

Your adapter should not be your first security wall.
It should act after Baobab has already decided the request is allowed.

## 8. When not to use a virtual document

Do not make a document virtual just because it talks to another service.

Stay with the normal Baobab database path if:

- you only need a webhook
- you only need a remote validation
- you only need to enrich the UI
- you need full Baobab child table, file, version, and relation behavior as the source of truth

Virtual documents are best for real external ownership, not light integrations.

## 9. Can a custom app use its own dependencies?

Yes.

Each custom app is a Maven module with its own `pom.xml`.

Example:

- [baobab-apps/baobab-task/pom.xml](C:\Users\DEVELOPER\Documents\Personal\Personal\Projects\baobab\baobab-apps\baobab-task\pom.xml)

That means a custom app can declare its own:

- HTTP clients
- JDBC drivers
- gRPC clients
- JSON libraries
- vendor SDKs
- test-only libraries

Example:

```xml
<dependencies>
    <dependency>
        <groupId>com.baobab</groupId>
        <artifactId>baobab-core</artifactId>
        <version>${project.version}</version>
    </dependency>

    <dependency>
        <groupId>org.springframework.boot</groupId>
        <artifactId>spring-boot-starter-web</artifactId>
    </dependency>

    <dependency>
        <groupId>org.postgresql</groupId>
        <artifactId>postgresql</artifactId>
        <scope>runtime</scope>
    </dependency>

    <dependency>
        <groupId>com.vendor</groupId>
        <artifactId>partner-sdk</artifactId>
        <version>2.4.1</version>
    </dependency>
</dependencies>
```

## 10. The important standalone runtime rule

There are two different moments to think about.

### Compile time

During workspace builds, Maven will resolve app dependencies normally because the app is a normal Maven module.

### Standalone server runtime

The standalone Baobab server dynamically loads installed app classes from:

- `target/classes`
- `target/test-classes`
- `classes`
- jars in the app root
- jars in the app's `lib/` directory

This means:

- adding a dependency to the app `pom.xml` is enough for compilation
- but if that dependency is required at standalone runtime and is not already on the server classpath, you must make its jar available to the app runtime

Today the safe app-local convention is:

- copy required runtime jars into `baobab-apps/<app>/lib/`

because the installed-app registrar already scans that directory.

## 11. Recommended way to ship app-owned runtime libraries

If your app needs runtime jars that the standalone server does not already have, add a Maven copy step that materializes them into `lib/`.

Example:

```xml
<build>
    <plugins>
        <plugin>
            <groupId>org.apache.maven.plugins</groupId>
            <artifactId>maven-dependency-plugin</artifactId>
            <version>3.8.1</version>
            <executions>
                <execution>
                    <id>copy-runtime-dependencies</id>
                    <phase>package</phase>
                    <goals>
                        <goal>copy-dependencies</goal>
                    </goals>
                    <configuration>
                        <includeScope>runtime</includeScope>
                        <outputDirectory>${project.basedir}/lib</outputDirectory>
                    </configuration>
                </execution>
            </executions>
        </plugin>
    </plugins>
</build>
```

Why this works:

- the app still builds as a normal Maven module
- the standalone Baobab server already loads jars from the app `lib/` directory
- `baobab app package` zips the whole module directory, so those runtime jars travel with the packaged app

## 12. Recommended developer workflow

For an externally-backed document:

1. create the document metadata in the app
2. mark it `virtual_document: true`
3. set `persistence_adapter`
4. implement a Spring `DocumentPersistenceAdapter` in the app package
5. add any needed client libraries to the app `pom.xml`
6. if those libraries are needed by the standalone server, materialize them into `lib/`
7. build the app
8. package and install the app
9. restart the server and verify the adapter path through normal document APIs

## 13. Short answer

### Can Baobab expose a document backed by another microservice or database?

Yes.
The current pattern is a virtual document plus a custom `DocumentPersistenceAdapter`.

### Can a custom app use its own dependencies?

Yes.
Declare them in the app's own `pom.xml`.
For standalone runtime dependencies, make sure their jars are available to the app loader, usually by copying them into the app's `lib/` directory.
