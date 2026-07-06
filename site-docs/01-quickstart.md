# Quickstart

This is the fastest way to understand a normal Baobab development loop.

## 1. Start from a workspace

A Baobab workspace normally contains:

- `baobab-core`
- `baobab-server`
- `baobab-apps/`
- `.baobab/`
- optionally `baobab-cli`

## 2. Create or install an app

Current CLI direction:

```powershell
cd baobab-cli
.\.venv\Scripts\python.exe .\baobab.py app create
```

The interactive create flow asks for:

- app name
- app description
- Java module path
- notes
- optional display label

## 3. Define a document

A normal document definition ends up with:

- metadata in `src/main/resources/baobab/metadata/<Document>.bresource.json`
- authoring schema in `src/main/resources/baobab/authoring/<Document>.document.json`
- generated Java classes under `document/`
- generated migrations under `db/changelog/updates/`

## 4. Write business logic

Put custom logic in:

- `service/` for document-level business operations
- `hooks/` for lifecycle reactions

Example:

```java
@Service
public class LoanService extends DocumentService<Loan> {

    public LoanService(BaobabDB baobabDB, BResourceRegistry resourceRegistry) {
        super(baobabDB, resourceRegistry, Loan.class);
    }

    public Loan disburse(Loan loan) {
        loan.setStatus("Disbursed");
        return save(loan);
    }
}
```

## 5. Start the server

Typical source workflow:

```powershell
set JAVA_HOME=C:\Program Files\Java\jdk-17.0.3.1
mvn -pl baobab-server -am spring-boot:run
```

Typical packaged workflow:

```powershell
java -Dbaobab.bootstrap.workspaceRoot=C:\path\to\workspace -jar baobab-server\target\baobab-server-0.1.0-SNAPSHOT.jar
```

## 6. What happens on startup

On every server start, Baobab:

1. locates the workspace
2. loads installed app manifests
3. registers document metadata
4. registers Spring components from installed apps
5. runs app changelogs
6. prepares runtime schema from current metadata
7. boots REST, WebSocket, hooks, files, and desk-facing runtime services

## 7. Default seeded users and tenants

Current development bootstrap also ensures baseline security state exists.

Seeded tenants currently include:

- `default`
- `tenant-alpha`

Seeded users currently include:

- `admin@baobab.local`
- `developer@baobab.local`

Seeded roles currently include:

- `System Manager`
- `Developer`

The developer user is intended for local desk authoring and testing. It can later be edited or deleted like a normal user document.
