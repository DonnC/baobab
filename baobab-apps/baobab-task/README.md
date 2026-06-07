# Baobab Task & Project Management Integration App

This is a demonstration app intended to showcase the ability of the **Baobab** framework to produce fully functional, multi-entity systems relying primarily on JSON metadata definitions.

## Features Added
- **Tasks**: Basic task documents linked to projects and users.
- **Projects**: Top-level entity managing tasks and timeline constraints securely.
- **Timesheets**: Logs operational time against Tasks and Projects natively.

## Testing Core Logic & Diagnostic Points
- Schema synchronization: Upon launching the `baobab-server`, Liquibase will dynamically digest `Project.bresource.json`, `Timesheet.bresource.json`, and `Task.bresource.json` into physical RDBMS constraints automatically mapped to dynamic documents.
- Hooks Strategy & Diagnostics: `TimesheetValidationHook.java` serves as a core diagnostic implementation proving the `HookManager`. It successfully reads the Parent (`Project`) metadata on `BEFORE_SAVE` of a `Timesheet` to reject any Timesheet submissions dated outside the core legal active timespan of the Project. 
- Core Security (RBAC): The generic `/api/resource/Task` and similar endpoints implement hard Spring `@PreAuthorize` restrictions evaluating permissions implicitly.

## Running Tests
Run `mvn test` from either the root or within this module director.
The `BaobabDocumentControllerTest` in the `baobab-server` module asserts that records like `Project` and `Task` are correctly bound and evaluated at the API edge level using standard Baobab JSON mappings.
