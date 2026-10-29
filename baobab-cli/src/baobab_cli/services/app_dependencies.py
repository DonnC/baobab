"""App-to-app dependencies declared in baobab-app.json.

Each entry is an app id (or artifact id), optionally followed by comma-separated
version constraints: "customer", "customer >=0.2.0,<1.0.0", "messaging ==1.4.2".
Framework entries such as "baobab-core" are always satisfied by the runtime.
"""
from __future__ import annotations

import json
import re
from dataclasses import dataclass
from pathlib import Path

FRAMEWORK = frozenset({'baobab-core', 'baobab-server'})
_OPERATORS = ('>=', '<=', '==', '!=', '>', '<')


@dataclass(frozen=True)
class Requirement:
    app: str
    constraints: tuple[tuple[str, str], ...]

    def __str__(self) -> str:
        return self.app + (' ' + ','.join(op + version for op, version in self.constraints) if self.constraints else '')


def parse(spec: str) -> Requirement:
    match = re.fullmatch(r'\s*([a-z][a-z0-9-]*)\s*(.*?)\s*', str(spec))
    if not match: raise ValueError(f'Invalid app dependency: {spec!r}')
    constraints = []
    for part in filter(None, (item.strip() for item in match[2].split(','))):
        operator = next((op for op in _OPERATORS if part.startswith(op)), '==')
        version = part[len(operator):].strip() if part.startswith(operator) else part
        version_key(version)  # Reject unparseable versions at declaration time.
        constraints.append((operator, version))
    return Requirement(match[1], tuple(constraints))


def version_key(version: str) -> tuple[tuple[int, ...], bool]:
    """Numeric release parts with trailing zeros removed; a suffix such as -SNAPSHOT sorts first."""
    match = re.fullmatch(r'\s*v?(\d+(?:\.\d+)*)(.*?)\s*', str(version))
    if not match: raise ValueError(f'Unsupported app version: {version!r}')
    numbers = [int(part) for part in match[1].split('.')]
    while numbers and numbers[-1] == 0: numbers.pop()
    return tuple(numbers), match[2] == ''


def satisfies(version: str, requirement: Requirement) -> bool:
    actual = version_key(version)
    checks = {'>=': lambda a, b: a >= b, '<=': lambda a, b: a <= b, '>': lambda a, b: a > b,
              '<': lambda a, b: a < b, '==': lambda a, b: a == b, '!=': lambda a, b: a != b}
    return all(checks[op](actual, version_key(expected)) for op, expected in requirement.constraints)


def requirements(manifest: dict) -> list[Requirement]:
    return [requirement for requirement in map(parse, manifest.get('dependencies') or [])
            if requirement.app not in FRAMEWORK]


def unmet(apps: list[dict]) -> list[str]:
    """Describe every unmet dependency within one final set of enabled app manifests."""
    by_name = {}
    for manifest in apps:
        by_name[manifest['app_id']] = manifest
        by_name[manifest['artifact_id']] = manifest
    problems = []
    for manifest in apps:
        for requirement in requirements(manifest):
            provider = by_name.get(requirement.app)
            if provider is None:
                problems.append(f"{manifest['app_id']} requires {requirement} (not installed or disabled)")
            elif provider is manifest:
                problems.append(f"{manifest['app_id']} cannot depend on itself")
            elif not satisfies(provider['version'], requirement):
                problems.append(f"{manifest['app_id']} requires {requirement} (installed {provider['version']})")
    return problems


def check(apps: list[dict], context: str = '') -> None:
    problems = unmet(apps)
    if problems:
        raise ValueError('Unmet app dependencies: ' + '; '.join(problems) + '.' + (' ' + context if context else ''))


def resulting_set(current: list[dict], *, add: list[dict] = (), remove: set[str] = frozenset()) -> list[dict]:
    """Apply incoming manifests (replacing by app id) and removals to the current enabled set."""
    incoming = {manifest['app_id'] for manifest in add}
    kept = [manifest for manifest in current if manifest['app_id'] not in incoming | set(remove)
            and manifest['artifact_id'] not in remove]
    return kept + list(add)


def module_manifest(module: Path) -> dict | None:
    """Read an app manifest from a source module or a compiled runtime app directory."""
    for path in (module / 'src/main/resources/baobab-app.json', module / 'baobab-app.json'):
        if path.is_file(): return json.loads(path.read_text(encoding='utf-8'))
    return None


def enabled_manifests(workspace) -> list[dict]:
    from baobab_cli.services.installed_apps_state import load_installed_apps_state
    manifests = []
    for entry in load_installed_apps_state(workspace).apps:
        if not (entry.installed and entry.enabled): continue
        manifest = module_manifest(workspace.apps_dir / entry.artifact_id)
        if manifest is not None: manifests.append(manifest)
    return manifests


def workspace_manifests(workspace) -> dict[str, dict]:
    """Every app module present in the workspace, keyed by both app id and artifact id."""
    found = {}
    if workspace.apps_dir.is_dir():
        for module in sorted(workspace.apps_dir.iterdir()):
            manifest = module_manifest(module) if module.is_dir() else None
            if manifest:
                found[manifest['app_id']] = manifest
                found[manifest['artifact_id']] = manifest
    return found


def dependency_artifacts(workspace, manifest: dict) -> set[str]:
    """Artifact ids of the Baobab apps this manifest depends on; their JARs ship in their own release."""
    present = workspace_manifests(workspace)
    return {present[r.app]['artifact_id'] for r in requirements(manifest) if r.app in present}


def module_closure(workspace, modules: list[str]) -> list[str]:
    """Add the app modules that selected app modules depend on, so Maven -am can build them first."""
    present = workspace_manifests(workspace)
    result, pending = list(dict.fromkeys(modules)), list(modules)
    while pending:
        module = pending.pop()
        manifest = module_manifest(workspace.root / module) if module.startswith('baobab-apps/') else None
        for requirement in requirements(manifest or {}):
            if requirement.app not in present:
                raise ValueError(f"{manifest['app_id']} requires {requirement}, which is not in {workspace.apps_dir}.")
            dependency = 'baobab-apps/' + present[requirement.app]['artifact_id']
            if dependency not in result:
                result.append(dependency); pending.append(dependency)
    return result
