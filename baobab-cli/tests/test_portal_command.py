"""The portal commands say what each value is, and ask for the ones left out."""
import json
from types import SimpleNamespace

import pytest
from typer.testing import CliRunner

from baobab_cli import interaction
from baobab_cli.cli import app
from baobab_cli.commands import portal as command


@pytest.fixture
def workspace(tmp_path, monkeypatch):
    def add(app_id, *portals):
        module = tmp_path / 'baobab-apps' / app_id
        resources = module / 'src/main/resources'
        (resources / 'baobab').mkdir(parents=True)
        (resources / 'baobab-app.json').write_text('{}')
        if portals:
            (resources / 'baobab/portals.json').write_text(json.dumps({'version': 1, 'portals': [
                {'id': name, 'prefix': f'/{name}', 'source': f'portals/{name}', 'metadata': {}} for name in portals]}))
        return SimpleNamespace(app_id=app_id, app_label=app_id.title(), manifest_path=resources / 'baobab-app.json')

    space = SimpleNamespace(apps=[], add=add, calls=[])
    monkeypatch.setattr(command, 'resolve_workspace', lambda: space)
    monkeypatch.setattr(command, 'discover_apps', lambda _: space.apps)
    monkeypatch.setattr(command, 'module_for', lambda _, owner: tmp_path / 'baobab-apps' / owner)
    monkeypatch.setattr(command, 'create_portal', lambda _, *values: space.calls.append(values) or tmp_path)
    monkeypatch.setattr(command, 'build_portal', lambda _, *values: space.calls.append(values) or tmp_path)
    return space


def run(*arguments, answers=None):
    return CliRunner().invoke(app, ['portal', *arguments], input=answers)


def test_create_names_every_value(workspace):
    result = run('create', '--app', 'task', '--name', 'customer', '--path', '/customer', '--no-install')
    assert result.exit_code == 0, result.output
    assert workspace.calls == [('task', 'customer', '/customer', False)]


def test_create_asks_for_what_is_missing_and_asks_again_after_a_wrong_answer(workspace, monkeypatch):
    monkeypatch.setattr(interaction, 'interactive', lambda: True)
    workspace.apps = [workspace.add('sales'), workspace.add('task')]
    result = run('create', answers='9\n2\nMy Portal\ncustomer\n\n')
    assert result.exit_code == 0, result.output
    assert '2. Task (task)' in result.output and '[/customer]' in result.output
    assert workspace.calls == [('task', 'customer', '/customer', True)]


def test_without_a_terminal_it_says_which_option_to_pass(workspace):
    workspace.apps = [workspace.add('sales'), workspace.add('task')]
    result = run('create', '--name', 'customer')
    assert result.exit_code != 0 and '--app' in result.output
    assert run('create', '--app', 'task').exit_code != 0
    assert workspace.calls == []


def test_the_only_portal_needs_no_question(workspace):
    workspace.apps = [workspace.add('sales'), workspace.add('task', 'operations')]
    result = run('build')
    assert result.exit_code == 0, result.output
    assert workspace.calls == [('task', 'operations')]


def test_an_app_without_portals_says_how_to_add_one(workspace):
    workspace.add('sales')
    result = run('build', '--app', 'sales')
    assert result.exit_code != 0 and 'portal create --app sales' in ' '.join(result.output.split())
