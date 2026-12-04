"""Directory-aware runtime operations, with one explicit process owner."""
from collections import deque
import json
import sys
from pathlib import Path
import re
import subprocess
from urllib.request import urlopen
from urllib.error import HTTPError, URLError
from baobab_cli.services import release
from baobab_cli.services.local_runtime import load_state
from baobab_cli.services.workspace import find_root

DEFAULTS = {'port': 8081, 'manager': 'cli', 'service': 'baobab.service', 'context_path': '', 'service_sudo': False}
# The installer grants its exact-command sudo rule to these units only, one per site.
INSTALLER_UNIT = re.compile(r'baobab(?:-[a-z][a-z0-9-]{1,30})?\.service')


def runtime(target: Path | None = None):
    root, production = find_root(target)
    if not production:
        raise ValueError('This command requires a compiled runtime, not a development workspace.')
    return release.runtime_workspace(root)


def validate_settings(value):
    if type(value.get('port')) is not int or not 1024 <= value['port'] <= 65535:
        raise ValueError('Runtime port must be between 1024 and 65535.')
    if value.get('manager') not in ('cli', 'systemd'):
        raise ValueError('Manager must be cli or systemd.')
    prefix = value.get('context_path')
    if not isinstance(prefix, str) or (prefix and not re.fullmatch(r'(?:/[A-Za-z0-9_-]+)+', prefix)):
        raise ValueError('Context path must be empty or a path such as /baobab, without a trailing slash.')
    if not re.fullmatch(r'[A-Za-z0-9_][A-Za-z0-9_.@-]*\.service', value.get('service', '')):
        raise ValueError('Supply a valid systemd unit name ending in .service.')
    if type(value.get('service_sudo')) is not bool:
        raise ValueError('service_sudo must be a boolean.')
    if value['service_sudo'] and (value['manager'] != 'systemd' or not INSTALLER_UNIT.fullmatch(value['service'])):
        raise ValueError('Installer sudo authorization is only for the units the installer creates: '
                         'baobab.service, or baobab-<site>.service for an additional site.')
    return value


def settings(workspace):
    path = workspace.config_dir / 'operator.json'
    value = json.loads(path.read_text(encoding='utf-8')) if path.exists() else {}
    if not isinstance(value, dict): raise ValueError('Invalid operator configuration.')
    return validate_settings(DEFAULTS | value)


def save_settings(workspace, changes):
    value = validate_settings(settings(workspace) | changes)
    path = workspace.config_dir / 'operator.json'
    pending = path.with_suffix('.pending')
    pending.write_text(json.dumps(value, indent=2) + '\n', encoding='utf-8')
    pending.replace(path)
    return value


def systemctl(workspace, config, action):
    validate_settings(config)
    if action not in ('start', 'stop', 'restart', 'is-active'):
        raise ValueError('Unsupported runtime service action.')
    if not sys.platform.startswith('linux'): raise ValueError('systemd operations require Linux.')
    shown = subprocess.run(['systemctl', 'show', config['service'], '--property=WorkingDirectory', '--property=ExecStart'],
                           capture_output=True, text=True, encoding="utf-8", errors="replace", check=False)
    properties = dict(line.split('=', 1) for line in shown.stdout.splitlines() if '=' in line)
    jar_argument = re.search(r'(?<!\S)' + re.escape(str(workspace.server_dir / 'server.jar')) + r'(?=$|[\s;}])', properties.get('ExecStart', ''))
    if shown.returncode or properties.get('WorkingDirectory') != str(workspace.root) or not jar_argument:
        raise ValueError('Configured systemd unit does not belong to this runtime; refusing to control it.')
    if action in ('start', 'restart'): release.validate_runtime(workspace)
    command = ['systemctl', '--no-ask-password', action, config['service']]
    if config['service_sudo'] and action != 'is-active':
        command = ['sudo', '-n', '--', '/usr/bin/systemctl', '--no-ask-password', action, config['service']]
    result = subprocess.run(command, capture_output=True, text=True, encoding="utf-8", errors="replace", check=False)
    if result.returncode and not (action == 'is-active' and result.returncode == 3):
        raise ValueError(f'systemctl {action} failed: {result.stderr.strip()}. Check the installed service authorization; no interactive authentication or CLI fallback is attempted.')
    return result.stdout.strip() or f'{config["service"]}: {action}'


def lifecycle(workspace, action, port=None):
    if action in ('start', 'restart'):
        from baobab_cli.services.upgrade_safety import require_start_allowed
        require_start_allowed(workspace)
    config = settings(workspace)
    selected = config['port'] if port is None else port
    validate_settings(config | {'port': selected})
    if config['manager'] == 'systemd':
        if load_state(workspace, 'engine'):
            raise ValueError('A CLI-owned engine is tracked. Stop it before using systemd.')
        if port is not None and port != config['port']:
            raise ValueError('systemd owns the port; update the unit and runtime configure together.')
        return systemctl(workspace, config, action)
    if action in ('stop', 'restart'): release.stop_runtime(workspace)
    if action in ('start', 'restart'):
        result = release.start_runtime(workspace, selected)
        save_settings(workspace, {'port': selected})
        return result
    return 'Runtime stopped; databases and files retained.'


def check_routes(workspace, port=None):
    """Probe public routes of a running runtime without credentials or record writes."""
    config = settings(workspace)
    host = f'http://127.0.0.1:{port or config["port"]}{config["context_path"]}'
    paths = ['/actuator/health/readiness']
    if (workspace.server_dir / 'desk/index.html').is_file(): paths.append('/desk-ui/login')
    for manifest in sorted(workspace.apps_dir.glob('*/baobab/portals.json')):
        paths.extend(item['prefix'] + '/' for item in json.loads(manifest.read_text(encoding='utf-8'))['portals'])
    result = {}
    for path in paths:
        with urlopen(host + path, timeout=10) as response:
            result[path] = response.status
            if path.startswith('/actuator') and json.load(response).get('status') != 'UP':
                raise ValueError('Runtime readiness is not UP')
    try:
        with urlopen(host + '/api/document/User', timeout=10) as response:
            raise ValueError(f'Protected document API unexpectedly returned {response.status} anonymously')
    except HTTPError as error:
        if error.code != 401: raise ValueError(f'Expected anonymous API denial; received {error.code}')
        result['anonymous document API'] = '401 (protected)'
    return result


def status(workspace, port=None):
    config = settings(workspace)
    release.validate_runtime(workspace)
    owner = systemctl(workspace, config, 'is-active') if config['manager'] == 'systemd' else load_state(workspace, 'engine')
    if config['manager'] == 'cli':
        owner = f'running (PID {owner["pid"]})' if owner else 'stopped / no tracked process'
    host = f'http://127.0.0.1:{port or config["port"]}{config["context_path"]}'
    try:
        with urlopen(host + '/actuator/health/readiness', timeout=5) as response:
            readiness = json.load(response).get('status', 'UNKNOWN')
    except (URLError, OSError): readiness = 'unreachable'
    return {'runtime': str(workspace.root), **config, 'owner_state': owner, 'readiness': readiness, 'checksums': 'verified'}


def logs(workspace, lines=100):
    config = settings(workspace)
    if config['manager'] == 'systemd':
        systemctl(workspace, config, 'is-active')  # Validate unit ownership before showing logs.
        result = subprocess.run(['journalctl', '-u', config['service'], '-n', str(lines), '--no-pager'],
                                capture_output=True, text=True, encoding="utf-8", errors="replace", check=False)
        if result.returncode: raise ValueError(result.stderr.strip())
        return result.stdout
    path = workspace.config_dir / 'logs/engine.out.log'
    if not path.exists(): return 'No log file yet. Start the runtime first.'
    with path.open(encoding='utf-8', errors='replace') as stream:
        return ''.join(deque(stream, maxlen=lines))
