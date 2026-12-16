"""Opt-in example data and frontend checks, exposed only through the Baobab CLI."""
from __future__ import annotations
import json
import os
import re
import subprocess
from datetime import date, timedelta
from pathlib import Path
from urllib.parse import urlencode, urlparse
from urllib.request import Request, urlopen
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


def seed_task_portal(owner: str, name: str, backend: str, tenant: str, username: str, password: str) -> dict:
    if (owner, name) != ('task', 'operations'):
        raise ValueError('This seed is only for the Task operations example.')
    parsed = urlparse(backend)
    safe_mount = parsed.path in ('', '/') or re.fullmatch(r'(?:/[A-Za-z0-9_-]+)+', parsed.path)
    if parsed.scheme not in ('http', 'https') or parsed.hostname not in ('127.0.0.1', 'localhost', '::1') or not safe_mount or parsed.query or parsed.fragment or parsed.username:
        raise ValueError('Example seeding only accepts a loopback backend origin with an optional safe mount path.')
    if not tenant.strip() or not password:
        raise ValueError('Tenant and password are required.')
    headers = {'Content-Type': 'application/json', 'X-Baobab-Tenant': tenant}
    def call(path: str, body: dict | None = None):
        data = json.dumps(body).encode() if body is not None else None
        with urlopen(Request(backend.rstrip('/') + path, data=data, headers=headers), timeout=30) as response:
            return json.load(response)
    login = call('/api/auth/login', {'username': username, 'password': password})
    headers['Authorization'] = 'Bearer ' + login['accessToken']
    today = date.today()
    # Project names delimit the demo namespace. A second run leaves edited demo records untouched.
    groups = [
        ('Customer self-service · Portal demo', 'Move customer onboarding from email chains to a clear, accountable self-service journey.', [
            ('Review customer onboarding evidence', 'Open', 'High', -2, 'Check identity evidence and flag missing documents before the review meeting.'),
            ('Resolve identity provider dependency', 'Blocked', 'High', 1, 'Waiting on the partner team to confirm claims and session expiry. Escalation owner: platform engineering.'),
            ('Design the document upload journey', 'In Progress', 'Medium', 3, 'Make progress, validation and retry behaviour clear for customers on slower connections.'),
            ('Confirm consent and retention wording', 'Open', 'Medium', 5, 'Legal review of the wording shown before the customer submits evidence.'),
            ('Map the approval handover', 'Done', 'Medium', -1, 'Agreed a clear review handover and rejection reason contract with operations.'),
            ('Run the customer walkthrough', 'Open', 'Low', 8, 'Walk through the end-to-end flow with a small customer cohort and capture friction points.')]),
        ('Partner API rollout · Portal demo', 'Bring a partner integration into service with clear contracts, safe retries and visible ownership.', [
            ('Sign off the partner API contract', 'Done', 'High', -3, 'Validated request schemas and agreed compatibility and error behaviour.'),
            ('Verify retry and duplicate handling', 'In Progress', 'High', 0, 'Prove that a retried submission cannot create two records. Include timeout and reconnect cases.'),
            ('Unblock partner sandbox access', 'Blocked', 'High', 2, 'Partner credentials have not arrived. Integration testing is waiting on access approval.'),
            ('Review external client permissions', 'Open', 'High', 4, 'Ensure the integration can only access the document types and actions it needs.'),
            ('Prepare the support runbook', 'Open', 'Medium', 7, 'Document who receives failures, how to trace a request and when to escalate.'),
            ('Publish integration examples', 'Open', 'Low', 10, 'Ship representative examples with realistic validation errors and safe secret handling.')]),
        ('Operations assurance · Portal demo', 'Reduce operational ambiguity with evidence, traceable decisions and rehearsed recovery.', [
            ('Reconcile the exception backlog', 'Open', 'High', -1, 'Review unresolved exceptions, classify root causes and assign next actions.'),
            ('Exercise the restore procedure', 'In Progress', 'High', 2, 'Restore an isolated test backup and verify document counts, attachments and permissions.'),
            ('Agree the approval escalation path', 'Done', 'Medium', -2, 'Operations and engineering agreed ownership for stalled approvals.'),
            ('Review the access audit sample', 'Open', 'Medium', 6, 'Check a representative sample of access grants against approved business responsibilities.'),
            ('Measure a realistic upload batch', 'Open', 'Medium', 9, 'Test expected file sizes and concurrency using an isolated test database; document limits.'),
            ('Write the incident handover notes', 'Open', 'Low', 12, 'Capture operating assumptions, known limitations and the next verification steps.')])]
    result = {'projects_created': 0, 'tasks_created': 0}
    try:
        for title, description, tasks in groups:
            existing = call('/api/document/Project?' + urlencode({'project_name': title, 'limit': 1}))
            project = existing[0] if existing else call('/api/document/Project', {
                'project_name': title, 'description': description, 'status': 'Planning',
                'start_date': (today-timedelta(days=7)).isoformat(), 'end_date': (today+timedelta(days=21)).isoformat()})
            if not existing: result['projects_created'] += 1
            for subject, status, priority, days, context in tasks:
                matches = call('/api/document/Task?' + urlencode({'subject': subject, 'project': project['id'], 'limit': 1}))
                if matches: continue
                payload = {'subject': subject, 'description': context, 'status': status, 'priority': priority,
                           'project': project['id'], 'due_date': (today+timedelta(days=days)).isoformat()}
                if subject == 'Review customer onboarding evidence':
                    payload['sub_task_items'] = [{'title': 'Confirm identity evidence is complete', 'status': 'Todo'},
                                                 {'title': 'Record the review decision and handover', 'status': 'Todo'}]
                call('/api/document/Task', payload)
                result['tasks_created'] += 1
    finally:
        # Never leave a CLI demo-seeding session active.
        request = Request(backend.rstrip('/')+'/api/auth/logout', data=b'{}', headers=headers)
        try:
            with urlopen(request, timeout=10): pass
        except OSError: pass
    return result
