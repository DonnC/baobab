# Baobab agent skills

Skills that teach a coding agent how Baobab works, so it builds apps the way the framework expects. Each folder holds one `SKILL.md`: a description that tells the agent when to load it, then the rules, APIs and commands for that area.

| Skill | Covers |
| --- | --- |
| [baobab](baobab/SKILL.md) | Start here: vocabulary, clone or runtime, rules that apply everywhere, known gaps |
| [baobab-apps](baobab-apps/SKILL.md) | Creating apps, manifests, repositories, dependencies, libraries, releases |
| [baobab-documents](baobab-documents/SKILL.md) | Metadata, field types, storage, naming, relations, generation, migrations |
| [baobab-business-logic](baobab-business-logic/SKILL.md) | Services, hooks, document methods, commands |
| [baobab-workflows](baobab-workflows/SKILL.md) | Approval workflows: files, committees, returns, My approvals, explaining a route |
| [baobab-data-access](baobab-data-access/SKILL.md) | REST API, files, `Baobab`, `BaobabDB`, raw SQL |
| [baobab-security](baobab-security/SKILL.md) | Sign-in, tokens, roles, record scopes, field policies, tenants |
| [baobab-forms](baobab-forms/SKILL.md) | Desk forms, client scripts, `frm`, custom buttons |
| [baobab-portals](baobab-portals/SKILL.md) | Portals, `@baobab/web`, guest routes, Web Pages |
| [baobab-background-work](baobab-background-work/SKILL.md) | Async hooks, jobs, schedules, realtime, metrics, error logs |
| [baobab-integrations](baobab-integrations/SKILL.md) | External systems, machine clients, virtual documents |
| [baobab-operations](baobab-operations/SKILL.md) | Docker, configuration, Nginx, backups and recovery |
| [baobab-cli](baobab-cli/SKILL.md) | Every command and flag |
| [baobab-testing](baobab-testing/SKILL.md) | Tests, diagnosis, load testing |

## Use them

**Over MCP, nothing to copy.** The documentation site serves these skills, and every docs page, from a read-only MCP server. Add it to any agent that supports remote MCP servers:

```text
https://docs.page/DonnC/baobab/mcp
```

The skills are its resources (`docs-page://skills/baobab`, `docs-page://skills/baobab-apps`, and so on), and its tools list and read the documentation pages. It always serves the default branch, so it stays current.

**As local files.** Copy the folders into the directory your agent loads skills from:

```bash
cp -r .agents/skills/baobab* /path/to/your/agent/skills/
```

An agent working inside a clone can read them where they are; [AGENTS.md](../../AGENTS.md) points it here.

Each skill is plain Markdown with `name` and `description` frontmatter. Local copies need updating when you update Baobab.

## Keep them accurate

Skills describe behaviour, so they change with the code. When a change alters an API, a command or a limit, update the matching skill in the same pull request, alongside `docs/`.
