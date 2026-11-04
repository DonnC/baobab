"""Sites on this server: each a separate installation with its own account, database, service and port."""
import json
import os
from pathlib import Path
from urllib.error import URLError
from urllib.request import urlopen

import typer
from rich.console import Console

app = typer.Typer(help="See the separate Baobab sites installed on this server.")
console = Console()

SYSTEM_REGISTRY = Path('/etc/baobab/sites')


def registries() -> list[Path]:
    """The installer records system sites in /etc/baobab/sites and --user sites in the user's config folder."""
    user = Path(os.environ.get('XDG_CONFIG_HOME') or Path.home() / '.config') / 'baobab' / 'sites'
    return [SYSTEM_REGISTRY, user]


def load_sites(locations: list[Path] | None = None) -> list[dict]:
    sites = []
    for registry in locations or registries():
        if not registry.is_dir():
            continue
        for path in sorted(registry.glob('*.json')):
            try:
                site = json.loads(path.read_text(encoding='utf-8'))
            except (OSError, ValueError):
                continue
            if isinstance(site, dict) and site.get('name'):
                sites.append(site)
    return sites


def readiness(site: dict) -> str:
    url = f"http://127.0.0.1:{site.get('port')}{site.get('context_path') or ''}/actuator/health/readiness"
    try:
        with urlopen(url, timeout=2) as response:
            return 'ready' if json.load(response).get('status') == 'UP' else 'starting'
    except (URLError, OSError, ValueError):
        return 'stopped'


@app.command('list')
def list_sites() -> None:
    """Every registered site, its port, service and whether it is answering."""
    sites = load_sites()
    if not sites:
        console.print('No sites are registered. The Linux installer registers each site it installs.')
        return
    width = max(len(site['name']) for site in sites)
    for site in sites:
        command = Path(str(site.get('command') or 'baobab')).name
        console.print(f"{site['name']:<{width}}  {readiness(site):<8}  127.0.0.1:{site.get('port')}{site.get('context_path') or ''}"
                      f"  {site.get('unit') or 'cli-managed'}  {command}", markup=False, highlight=False)
