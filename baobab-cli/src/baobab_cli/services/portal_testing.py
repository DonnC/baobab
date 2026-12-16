"""Run a portal's own unit tests."""
from __future__ import annotations
import json
import os
import subprocess
from pathlib import Path
from baobab_cli.services.portals import angular_command, portal_source
from baobab_cli.services.workspace import Workspace


def uses_karma(source: Path) -> bool:
    projects = json.loads((source / 'angular.json').read_text(encoding='utf-8')).get('projects', {})
    return any(project.get('architect', {}).get('test', {}).get('builder', '').endswith(':karma')
               for project in projects.values())


def test_portal(workspace: Workspace, owner: str, name: str) -> None:
    source, _ = portal_source(workspace, owner, name)
    if not (source / 'node_modules/@angular/cli/bin/ng.js').is_file():
        from baobab_cli.services.portals import install_portal
        install_portal(workspace, owner, name)
    environment = dict(os.environ, NG_CLI_ANALYTICS='false')
    if os.name == 'nt' and not environment.get('CHROME_BIN'):
        for browser in (Path('C:/Program Files/Google/Chrome/Application/chrome.exe'),
                        Path('C:/Program Files (x86)/Microsoft/Edge/Application/msedge.exe')):
            if browser.is_file():
                environment['CHROME_BIN'] = str(browser)
                break
    # Angular 22 scaffolds Vitest, which runs without a browser; Karma portals need a headless one.
    browser = ['--browsers=ChromeHeadless'] if uses_karma(source) else []
    subprocess.run(angular_command(workspace, source) + ['test', '--watch=false', '--progress=false', *browser],
                   cwd=source, env=environment, check=True)
