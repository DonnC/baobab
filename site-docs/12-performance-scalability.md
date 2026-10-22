# Performance and Scalability

Baobab is designed for strong developer ergonomics, but high-traffic environments still need deliberate design choices.

## Main cost centers

- JSON parsing for full document morphing
- relation hydration
- reflection-based field mapping
- repeated metadata lookups
- large list views with full object hydration
- hook chains with expensive side effects

## Performance strategy

### 1. Use the right fetch tier

- full morph for business logic
- projections for lists and grids
- single-value fetches for validations

### 2. Keep hot-path fields physical

Put high-frequency query and filter fields in normal columns.

Examples:

- status
- workflow state
- assignment ids
- queue state
- tenant and ownership fields

### 3. Cache safe things

Good cache candidates:

- metadata registries
- document snapshots
- option lookups
- file descriptors

Bad cache candidates:

- mutable cross-tenant data without tenant isolation
- anything where invalidation is unclear

### 4. Use async hooks for non-critical side effects

Do not block a financial save on a notification if the business does not require it.

### 5. Keep list endpoints paginated

Never assume a desk list or public API can safely pull everything.

## High-load thinking

For banking or health-sector workloads, plan for:

- strict tenant isolation
- strong auditability
- reliable backups
- id-based relations
- predictable migration ordering
- explicit failure behavior in sync hooks

## Practical metrics to watch

- save latency by document type
- hook execution time
- hook failure counts
- list query timings
- cache hit ratios
- background job queue depth
- file upload throughput

