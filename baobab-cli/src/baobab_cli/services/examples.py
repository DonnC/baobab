"""Reference sources are available without granting installation or starting their workers."""
import json
from baobab_cli.interaction import confirm, interactive
from baobab_cli.services.installed_apps_state import load_installed_apps_state, upsert_installed_app

CATALOG = {"task": "Projects, tasks, timesheets and a portal", "browser-demo": "Optional browser RPA; worker/browser installed separately"}


def select_examples(workspace, requested=None, *, skip=False):
    requested = list(dict.fromkeys(requested or []))
    if skip and requested:
        raise ValueError("Choose --example or --no-examples, not both")
    for name in requested:
        if name not in CATALOG:
            raise ValueError("Unknown example; choose task or browser-demo")
    marker = workspace.config_dir / "example-selection.json"
    if not skip and not requested and not marker.exists() and interactive():
        installed = {app.app_id for app in load_installed_apps_state(workspace).apps if app.installed}
        requested = [name for name, description in CATALOG.items() if name not in installed
                     and confirm(f"Install optional {name} example? {description}", default=False)]
    elif not skip and not requested:
        return []
    # Validate every source before changing the installation registry.
    for name in requested:
        if not (workspace.apps_dir / ("baobab-" + name) / "src/main/resources/baobab-app.json").is_file():
            raise ValueError(f"Example source is unavailable: {name}. Install its separate app release instead.")
    for name in requested:
        upsert_installed_app(workspace, name, "baobab-" + name)
    marker.parent.mkdir(parents=True, exist_ok=True)
    marker.write_text(json.dumps({"selected": requested}, indent=2) + "\n")
    return requested
