# RPA Documentation Follow-up

Site MDX changes are deferred until the code refactor is verified.

- Central SDK layout and independent Java/Python installation.
- Clear native Java app versus standalone external bot projects and IntelliJ profile.
- Single-source workflow versions, immutable pins and upgrade/drain behavior.
- Typed failures, effect certainty and recovery boundaries.
- Operator-approved external registration and authenticated management clients.
- Run-owned data/checkpoints/resources, guarded mutations and tenant isolation.
- Canonical opaque account references, manager-wide exclusivity and host-local standalone quarantine; no cross-host local-lock guarantee.
- Verified native/standalone/managed Java and Selenium flows, SDK packaging, and the standalone Java offline-engine boundary.
- Standalone versus managed execution, scheduling and continuous ingestion.
- Replace obsolete example/SDK paths in the site docs only after acceptance.
- CLI reference and testing page: `baobab rpa data RUN_ID --revision N --data JSON`, refused-request messages, and `baobab test automation`.
- `docs/build/automation.mdx` still shows `app create --rpa python|external`, which the CLI now refuses; independent bots use `rpa create`.
- `docs/reference/automation-design.mdx`: persistence is decided (Liquibase changelog, normalised tables, `RunOrigin` lineage and reference); remove banking jargon and the line about an earlier proposal's "v2 workers".
- Step 3: runs about documents (`--reference`, `StartOptions`, `reference=`), child runs, `rpa list`, the Automation Run and Automation Bot documents, the seeded automation roles, the bot tab beside forms, and publishing external bots from Desk.
- Step 4: triggers (document, poll), the inbox, `AutomationIngressAdapter`, bot search and start by name, parent and child bots (`start_bot`, `children`, the `children` event), Desk's Run buttons, the portal SDK's bot methods, and `baobab test automation --desk --live`.
