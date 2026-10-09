#!/usr/bin/env bash
# Narrow recovery for the published 20261009 systemd JAR-path failure.
# Never deletes the existing runtime, users, files or PostgreSQL database.
set -Eeuo pipefail
umask 077
[[ $EUID == 0 ]] || { echo 'Run with sudo.'; exit 1; }
unit=/etc/systemd/system/baobab.service
[[ -f "$unit" && ! -L "$unit" ]] || { echo 'Expected regular Baobab service file missing.'; exit 1; }
[[ -f /srv/baobab/runtime/server.jar && -f /srv/baobab/.baobab/production-runtime.json ]] || { echo 'Expected compiled runtime missing.'; exit 1; }
grep -Fxq 'WorkingDirectory=/srv/baobab' "$unit"
grep -Fxq 'User=baobab' "$unit"
grep -Fq ' -jar /srv/baobab/runtime/server/server.jar ' "$unit" || { echo 'Not the known failure. Refusing to modify an unfamiliar service.'; exit 1; }
state=$(systemctl is-active baobab.service || true)
[[ "$state" == inactive || "$state" == failed ]] || { echo 'Service is running or transitioning; recovery refused.'; exit 1; }
[[ -x /usr/local/bin/baobab && -f /opt/baobab-cli/launch.py ]] || { echo 'Existing CLI launcher missing.'; exit 1; }
backup=$(mktemp -d /var/tmp/baobab-resume.XXXXXX)
cp -a "$unit" "$backup/baobab.service"
printf 'Existing unit backed up at %s\n' "$backup"
python3 - <<'PY'
from pathlib import Path
unit = Path('/etc/systemd/system/baobab.service')
text = unit.read_text()
old = ' -jar /srv/baobab/runtime/server/server.jar '
assert text.count(old) == 1
unit.write_text(text.replace(old, ' -jar /srv/baobab/runtime/server.jar '))
PY
systemctl daemon-reload
baobab runtime configure --target /srv/baobab --manager systemd --service baobab.service --port 8081 --context-path /baobab
systemctl enable baobab.service
baobab start --target /srv/baobab
python3 - <<'PY'
import json, time
from urllib.request import urlopen
deadline = time.monotonic() + 180
while time.monotonic() < deadline:
    try:
        with urlopen('http://127.0.0.1:8081/baobab/actuator/health/readiness', timeout=3) as response:
            if json.load(response).get('status') == 'UP':
                break
    except (OSError, ValueError):
        pass
    time.sleep(1)
else:
    raise SystemExit('Startup failed. Existing files were preserved. Inspect: sudo journalctl -u baobab.service -n 100 --no-pager')
PY
baobab release status --target /srv/baobab
echo 'Existing setup resumed and packaged routes verified.'
echo 'If startup fails, inspect: sudo journalctl -u baobab.service -n 100 --no-pager'
