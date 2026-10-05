"""Run a Task portal browser workflow against an owned, disposable H2 server only."""
from __future__ import annotations
import base64
import json
import os
import socket
import subprocess
from datetime import datetime, timezone
from pathlib import Path
from urllib.request import Request, urlopen
from uuid import uuid4
from baobab_cli.services.java_runtime import resolve_java, workspace_java_args
from baobab_cli.services.load_testing import isolated_settings, provenance, stop_owned_process
from baobab_cli.services.local_runtime import wait_until_ready
from baobab_cli.services.maven import server_jar_path
from baobab_cli.services.portals import portal_source
from baobab_cli.services.portal_example import seed_task_portal
from baobab_cli.services.prerequisites import resolve_node
from baobab_cli.services.workspace import Workspace


def run_portal_e2e(workspace: Workspace, owner: str, name: str, timeout: int = 180, *, runtime: Workspace | None = None, context_path: str = '') -> Path:
    import re
    if context_path and not re.fullmatch(r'(?:/[A-Za-z0-9_-]+)+', context_path):
        raise ValueError('Context path must be empty or slash-prefixed segments without a trailing slash.')
    if (owner, name) != ('task', 'operations'):
        raise ValueError('This end-to-end workflow is for the Task operations example only.')
    source, portal = portal_source(workspace, owner, name)
    if not (source / 'node_modules/playwright/package.json').is_file():
        raise ValueError('Install locked portal dependencies with portal install task operations first.')
    browser = os.environ.get('CHROME_BIN')
    if not browser:
        for candidate in ('C:/Program Files/Google/Chrome/Application/chrome.exe',
                          'C:/Program Files (x86)/Microsoft/Edge/Application/msedge.exe'):
            if Path(candidate).is_file(): browser = candidate; break
    if not browser or not Path(browser).is_file():
        raise ValueError('Set CHROME_BIN to an installed Chromium/Chrome/Edge executable for end-to-end tests.')
    jar = runtime.server_dir / 'server.jar' if runtime else server_jar_path(workspace.server_dir)
    boot_workspace = runtime or workspace
    with socket.socket() as listener:
        listener.bind(('127.0.0.1', 0)); port = listener.getsockname()[1]
    run_id = str(uuid4())
    root, settings = isolated_settings(boot_workspace, run_id, port)
    root.mkdir(parents=True, exist_ok=False)
    if context_path:
        settings['server.servlet.context-path'] = context_path
    host = f'http://127.0.0.1:{port}{context_path}'
    manifest = {'run_id':run_id, 'status':'starting', 'database':'owned disposable H2 memory',
                'started_at_utc':datetime.now(timezone.utc).isoformat(), 'host':host, 'portal_prefix':portal['prefix'],
                'runtime_root': str(boot_workspace.root), 'compiled_only': runtime is not None,
                'test_kind':'functional browser workflow; not a capacity benchmark', **provenance(workspace,jar)}
    if runtime:
        manifest['app_releases'] = [json.loads(path.read_text(encoding='utf-8'))
                                   for path in sorted(runtime.apps_dir.glob('*/release.json'))]
    command = [resolve_java(), *workspace_java_args(boot_workspace.root), f'-Dbaobab.bootstrap.workspaceRoot={boot_workspace.root}',
               '-jar', str(jar), *[f'--{key}={value}' for key,value in settings.items()]]
    environment = {key:value for key,value in os.environ.items() if not key.startswith(('SPRING_', 'BAOBAB_DATASOURCE_'))}
    process = None
    try:
        with (root/'server.log').open('wb') as output:
            process = subprocess.Popen(command,cwd=boot_workspace.root,env=environment,stdout=output,stderr=subprocess.STDOUT,
                                       creationflags=subprocess.CREATE_NO_WINDOW if os.name=='nt' else 0,start_new_session=os.name!='nt')
        print(f'Isolated portal test server: {host}. Results: {root}',flush=True)
        wait_until_ready(host+'/actuator/health/readiness',root/'server.log',timeout=timeout,health=True,pid=process.pid)
        basic = 'Basic '+base64.b64encode(b'developer-client:developer-secret').decode()
        with urlopen(Request(host+'/api/testing/identity',headers={'Authorization':basic}),timeout=15) as response:
            if json.load(response).get('runId') != run_id:
                raise ValueError('Unowned test server; refusing to seed or test.')
        manifest['seed'] = seed_task_portal(owner,name,host,'default','developer@baobab.local','developer-secret')
        environment.update(BAOBAB_PORTAL_TEST_HOST=host, BAOBAB_PORTAL_TEST_RUN_ID=run_id, BAOBAB_PORTAL_TEST_RESULTS=str(root),
                           BAOBAB_PORTAL_PREFIX=portal['prefix'], CHROME_BIN=browser)
        if runtime and (runtime.server_dir / 'desk/index.html').is_file():
            environment['BAOBAB_PORTAL_TEST_DESK'] = 'true'
        with (root/'browser.log').open('wb') as output:
            result = subprocess.run([resolve_node(),str(source/'tests/portal.e2e.mjs')],cwd=source,env=environment,
                                    stdout=output,stderr=subprocess.STDOUT,timeout=180,check=False)
        if result.returncode:
            raise ValueError(f'Portal end-to-end verification failed; inspect {root / "browser.log"} and portal-failure.png')
        manifest['status'] = 'passed'
        return root
    except BaseException as error:
        manifest.update(status='failed',error=str(error)); raise
    finally:
        try:
            if process is not None: stop_owned_process(process)
        except BaseException as error:
            manifest.update(status='failed',cleanup_error=str(error)); raise
        finally:
            manifest['server_stopped'] = process is None or process.poll() is not None
            (root/'portal-e2e.json').write_text(json.dumps(manifest,indent=2)+'\n',encoding='utf-8')
