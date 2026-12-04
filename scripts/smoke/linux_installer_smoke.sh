#!/usr/bin/env bash
# Real, fresh user-mode installation from baobab-install.sh; never adopts an existing runtime.
set -Eeuo pipefail
[[ $# == 1 ]] || { echo 'Usage: bash scripts/smoke/linux_installer_smoke.sh dist/baobab-install.sh'; exit 2; }
# Copy off a Windows mount once, as an operator copies the file to a server.
installer=$(mktemp -d /tmp/baobab-installer-input.XXXXXX)/baobab-install.sh
cp -- "$1" "$installer"
root=$(mktemp -d /tmp/baobab-installer-verification.XXXXXX)
prefix="$root/runtime"
cli="$prefix-cli/bin/baobab"
cleanup() { [[ ! -x "$cli" ]] || "$cli" stop --target "$prefix"; }
trap cleanup EXIT
printf 'Disposable verification root: %s\n' "$root"
# Public synthetic fixture, not a recommended human password or installed default.
password='Baobab-Disposable-20261015!'
printf 'h2\n%s\n%s\n%s\n%s\n' "$password" "$password" "$password" "$password" |
  XDG_CONFIG_HOME="$root/config" bash "$installer" --user --prefix "$prefix" --port 8091
"$cli" status --target "$prefix"
"$prefix-cli/venv/bin/python" - "$prefix" "$password" <<'PY'
import json, sys, subprocess
from pathlib import Path
from urllib.request import Request, urlopen
root, password = Path(sys.argv[1]), sys.argv[2]
assert json.loads((root / '.baobab/installed-apps.json').read_text())['apps'] == []
assert (root / '.baobab/data/baobab.mv.db').is_file(), 'Configured H2 file was not used'
assert not (root / 'baobabDb.mv.db').exists(), 'Unintended fallback database created'
outside = subprocess.run([str(root) + '-cli/bin/baobab', 'app', 'list'], cwd=root.parent,
                         capture_output=True, text=True, check=True)
assert json.loads(outside.stdout)['apps'] == [], 'Installed CLI should find its runtime from outside its directory'
request = Request('http://127.0.0.1:8091/baobab/api/auth/login',
    json.dumps({'username': 'admin@baobab.local', 'password': password}).encode(),
    {'Content-Type': 'application/json', 'X-Baobab-Tenant': 'default'})
with urlopen(request, timeout=30) as response:
    assert response.status == 200
with urlopen('http://127.0.0.1:8091/baobab/desk-ui/login', timeout=30) as response:
    assert response.status == 200
print('PASS: user-mode install from baobab-install.sh, configured H2, zero apps, Desk and local login')
PY
printf 'Verification succeeded; disposable evidence retained in %s\n' "$root"
