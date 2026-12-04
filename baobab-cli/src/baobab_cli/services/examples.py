"""Reference sources are available without granting installation or starting their workers."""
import json
from baobab_cli.interaction import confirm, interactive
from baobab_cli.services.installed_apps_state import load_installed_apps_state, upsert_installed_app

CATALOG = {"task": "Projects, tasks, timesheets and a portal, with sample records",
           "java-rpa-playwright": "A Java Playwright bot that runs inside Baobab"}
ALIASES = {"playwright-demo": "java-rpa-playwright"}


def select_examples(workspace, requested=None, *, skip=False):
    requested = list(dict.fromkeys(ALIASES.get(name,name) for name in (requested or [])))
    if skip and requested:
        raise ValueError("Choose --example or --no-examples, not both")
    for name in requested:
        if name not in CATALOG:
            raise ValueError("Unknown example; choose " + ", ".join(CATALOG))
    marker = workspace.config_dir / "example-selection.json"
    if not skip and not requested and not marker.exists() and interactive():
        installed = {app.app_id for app in load_installed_apps_state(workspace).apps if app.installed}
        requested = [name for name, description in CATALOG.items() if name not in installed
                     and confirm(f"Install optional {name} example? {description}", default=False)]
    elif not skip and not requested:
        return []
    # Validate every source before changing the installation registry.
    for name in requested:
        source = workspace.apps_dir / ("baobab-" + name) / "src/main/resources/baobab-app.json"
        if not source.is_file():
            raise ValueError(f"Example source is unavailable: {name}. Install its separate app release instead.")
    for name in requested:
        # Examples are for exploring, so they come with their sample records.
        upsert_installed_app(workspace, name, "baobab-" + name, sample_data=True)
    marker.parent.mkdir(parents=True, exist_ok=True)
    marker.write_text(json.dumps({"selected": requested}, indent=2) + "\n")
    return requested
