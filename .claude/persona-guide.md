# Running a tester persona

Follow repository `AGENTS.md` and the caller's current scope/permissions. Personas run **one at a time**; do not launch
other personas or delegate. Assess by default: findings do not authorize framework fixes.

## Scope and fixtures

- Record persona, brief, date, short commit, relevant uncommitted changes and target/runtime. Say if the running build
  is unknown. Never dump environment variables or secret configuration.
- Use a unique run id, e.g. `amara-20261228-143000`, adding a suffix if needed. Keep artifacts and a small `run.md` in
  `.baobab/persona-scratch/<run-id>/`; list resources you create, including users/apps/processes/containers.
- Choose 3–5 scenarios (fewer for substantial journeys): ordinary use, important refusal/failure, boundary/recovery.
  State observable expectations first, citing requirements/docs or a labelled assumption. Finish a journey before expanding.
- Start fresh unless asked to continue/retest. Prior findings are not the checklist. On continuation, validate saved
  fixtures/build; date carried-forward evidence and flag changed assumptions.
- Developer access is for setup or developer work. Test business journeys as an appropriate restricted user with a
  real sign-in. Actor headers prepare fixtures, not prove session enforcement. Keep passwords in memory and use current
  local sign-in instructions rather than assuming defaults. Record each scenario's role/authentication mode.

## Environment

- Preserve services already running, existing apps/data/settings and user homes. Never delete local DB/file folders,
  reset a home or replace an existing workflow. Stop/restart/uninstall/delete only owned resources. Isolate tests needing
  system changes. Follow an explicit keep-fixtures instruction and list retained resources and safe cleanup steps.
- No tracked framework edits, commits, pushes, public issues, software/image installs or dependency replacement.
  App-building personas may write their own isolated apps. Never run setup/npm installation over a local Vant build.
- Before triggering messages, bots, models or integrations, establish local sinks/isolated configuration. Otherwise
  choose a non-triggering case or mark blocked. No real notifications, external side effects, paid model calls or paid
  security services. A local endpoint can still call an external system.
- Use the session-approved Playwright route; a project helper only when permitted. Never bypass a site/action denial.
  Missing browser access is blocked browser coverage; HTTP/source checks are different evidence.
- Use synthetic records/canaries. Never save real secrets/personal data in requests, logs, screenshots or video;
  redact before saving. Do not demonstrate leaks with real secret prefixes.

## Evidence and budget

Update this compact ledger in `run.md` after each scenario:

| Scenario / role / auth | Expected | Actual | Status | Evidence |
| --- | --- | --- | --- | --- |
| Short description | Observable outcome | Verified result | Pass / Fail / Blocked / Not tested | Path or command |

Pass requires the expected state, not just a success response. Blocked means a prerequisite prevented execution;
not tested means no exercise. Neither counts as a pass. Label evidence **browser / API / isolated test / source-only**.
Separate reproduced failure from inferred cause; behaviour matching docs but missing a need is a product gap.

For each finding keep an id (`F01`, qualified by run id in indexes), demonstrated impact/severity, minimal sanitized reproduction, expected/actual result and
source path/line/commit where relevant. Credit strengths by the same standard. Do not generalize one refusal or one failure.

Reuse fixtures/scripts; batch independent reads; inspect focused output. After reproduction, one useful scope/control check
usually suffices. Do not retry unchanged blockers; continue independent work. Use the smallest relevant test first.
Tool budgets are ceilings, not targets: at about 80% reserve time for evidence/progress/reporting. Take decisive screenshots;
video only when requested or necessary. Timings name workload, samples, warm/cold state and resources; one timing is no
percentile/capacity proof. Resource measurements are not automatically provider billing units.

## Report and findings

After gathering a finding's evidence, deduplicate against the relevant private index: reuse ids, append dated evidence, identify
regressions, and never declare a fix without its affected check. General gaps use `.baobab/issues.md`, under
`## New (from personas)`; security/database personas use their specified indexes. Never publish security details.

Write a new timestamped report at the persona's path, without overwriting earlier runs:

1. **Verdict/scope:** build, workload, main limitation; distinguish documented success from a workaround.
2. **Coverage:** pass/fail/blocked/not-tested counts and ledger link. Unverified work remains visible.
3. **Findings and strengths:** severity, ids and evidence links; full reproductions stay in artifacts.
4. **Do first:** up to three feasible priorities (five for a project), owning surface and tradeoffs; no fixes.
5. **Handoff:** next unfinished scenario, fixture/evidence paths, retained resources and cleanup outcome.

Word budgets limit the summary, not necessary reproduction evidence. Return report path and scoped verdict, plus any
concrete blocker/environment change the caller must know. Claim only work completed.
