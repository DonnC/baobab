#!/usr/bin/env bash
# Real, fresh user-mode installation; never adopts an existing runtime.
set -Eeuo pipefail
[[ $# == 2 ]] || { echo 'Usage: bash tests/linux_installer_smoke.sh INSTALLER FRAMEWORK_ZIP'; exit 2; }
installer=$(realpath -- "$1")
package=$(realpath -- "$2")
root=$(mktemp -d /tmp/baobab-wizard-verification.XXXXXX)
prefix="$root/runtime"
cli="$prefix-cli/bin/baobab"
cleanup() { [[ ! -x "$cli" ]] || "$cli" stop --target "$prefix"; }
trap cleanup EXIT
printf 'Disposable verification root: %s\n' "$root"
# Public synthetic fixture, not a recommended human password or installed default.
printf 'h2\nBaobab-Disposable-20261015!\nBaobab-Disposable-20261015!\nBaobab-Disposable-20261015!\nBaobab-Disposable-20261015!\n' |
  bash "$installer" "$package" --user --prefix "$prefix"
"$cli" status --target "$prefix"
"$prefix-cli/venv/bin/python" - "$prefix" <<'PY'
import json, sys, subprocess
from pathlib import Path
from urllib.request import Request, urlopen
root = Path(sys.argv[1])
assert json.loads((root / '.baobab/installed-apps.json').read_text())['apps'] == []
assert not list((root / 'baobab-apps').glob('*/app.jar'))
assert (root / '.baobab/data/baobab.mv.db').is_file(), 'Configured H2 file was not used'
assert not (root / 'baobabDb.mv.db').exists(), 'Unintended fallback database created'
outside = subprocess.run([str(root) + '-cli/bin/baobab', 'app', 'list'], cwd=root.parent,
                         capture_output=True, text=True, check=True)
assert json.loads(outside.stdout)['apps'] == [], 'Installed CLI should find its runtime from outside its directory'
request = Request('http://127.0.0.1:8081/baobab/api/auth/login',
    json.dumps({'username': 'admin@baobab.local', 'password': 'Baobab-Disposable-20261015!'}).encode(),
    {'Content-Type': 'application/json', 'X-Baobab-Tenant': 'default'})
with urlopen(request, timeout=30) as response:
    assert response.status == 200
with urlopen('http://127.0.0.1:8081/baobab/desk-ui/login', timeout=30) as response:
    assert response.status == 200
print('PASS: real Linux wizard, configured H2, zero apps, Desk and local login')
PY
printf 'Verification succeeded; disposable evidence retained in %s\n' "$root"
