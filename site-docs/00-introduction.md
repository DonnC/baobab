# Baobab

Baobab is a metadata-driven application framework for building document-centric business systems on Java and Spring Boot.

Its main goal is simple:

- let developers define documents once
- let the framework generate the boring parts
- let business logic live in typed Java services and hooks
- let the desk UI render from persisted authoring metadata

Baobab is not just a CRUD engine.

It is a runtime that combines:

- document metadata
- generated Java models
- database schema preparation
- lifecycle hooks
- realtime events
- file storage
- desk-facing authoring payloads
- app installation and workspace bootstrapping

## Core idea

Baobab treats a business record as one logical document even when its data is physically split between:

- normal SQL columns
- a JSON payload
- child tables
- linked records

That unified developer experience is what the framework calls the "magic morph".

## High-level shape

```mermaid
flowchart LR
    A["Authoring JSON and metadata"] --> B["Baobab registries"]
    B --> C["Generated Java models"]
    B --> D["Runtime schema preparation"]
    C --> E["DocumentService and BaobabDB"]
    D --> E
    E --> F["Hooks and listeners"]
    E --> G["REST and WebSocket APIs"]
    G --> H["Baobab desk and client apps"]
```

## What Baobab gives you

- Typed Java document classes for business logic
- Metadata-driven persistence and fetch behavior
- Hook lifecycle with sync and async execution
- Runtime schema preparation on every server boot
- Desk-friendly runtime payloads for forms and client scripts
- App-based modular structure with installable workspaces
- A Python CLI for local operations and packaging workflows

## What Baobab expects from you

- Define documents clearly
- Keep business logic in services and hooks
- Treat metadata as the source of truth
- Use the standard runtime fetch and save APIs if you want the framework guarantees

