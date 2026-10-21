#!/usr/bin/env bash
# Destructive only to this test's fresh installation; refuses pre-existing state.
set -Eeuo pipefail
[[ $EUID == 0 && $# == 2 ]] || { echo 'Usage (root, disposable host): bash tests/linux_systemd_installer_smoke.sh INSTALLER ZIP'; exit 2; }
installer=$(realpath -- "$1")
package=$(realpath -- "$2")
# Avoid repeated cross-filesystem ZIP reads when invoked from a Windows checkout.
inputs=$(mktemp -d /var/tmp/baobab-systemd-inputs.XXXXXX)
cp -- "$installer" "$inputs/install.sh"
cp -- "$package" "$inputs/release.zip"
cp -- "$package.sha256" "$inputs/release.zip.sha256"
installer="$inputs/install.sh"
package="$inputs/release.zip"
for path in /srv/baobab /opt/baobab-cli /usr/local/bin/baobab /etc/systemd/system/baobab.service /etc/sudoers.d/baobab-service-control /etc/polkit-1/rules.d/49-baobab.rules; do
  [[ ! -e "$path" && ! -L "$path" ]] || { echo "Existing state; refusing test: $path"; exit 1; }
done
! getent passwd baobab >/dev/null || { echo 'Existing account; refusing test'; exit 1; }
! getent group baobab >/dev/null || { echo 'Existing group; refusing test'; exit 1; }
[[ $(systemctl show baobab.service --property=LoadState --value) == not-found ]] || exit 1
bash "$installer" "$package" --check
owned=false
cleanup() {
  $owned || return 0
  # Fixed targets verified absent above. Preserve test database/config as evidence.
  systemctl stop baobab.service || return
  ! systemctl is-active --quiet baobab.service || return
  local archive destination
  archive=$(mktemp -d /var/tmp/baobab-systemd-verification.XXXXXX)
  chmod 700 "$archive"
  journalctl -u baobab.service -n 150 --no-pager > "$archive/service.log"
  systemctl disable baobab.service
  for path in /etc/systemd/system/baobab.service /etc/sudoers.d/baobab-service-control /usr/local/bin/baobab /srv/baobab /opt/baobab-cli; do
    [[ ! -L "$path" ]] || { echo "Unexpected symlink; cleanup halted: $path"; return 1; }
    case "$path" in
      /usr/local/bin/baobab) destination=baobab-command;;
      /srv/baobab) destination=runtime;;
      /opt/baobab-cli) destination=cli;;
      *) destination=$(basename "$path");;
    esac
    [[ ! -e "$path" ]] || mv -- "$path" "$archive/$destination"
  done
  systemctl daemon-reload
  userdel baobab
  if getent group baobab >/dev/null; then groupdel baobab; fi
  echo "Private synthetic test evidence: $archive"
}
trap cleanup EXIT
# The installer owns rollback until it returns success.
printf 'h2\nBaobab-Systemd-Test-20261020!\nBaobab-Systemd-Test-20261020!\nBaobab-Systemd-Test-20261020!\nBaobab-Systemd-Test-20261020!\n' | bash "$installer" "$package"
owned=true
baobab --version
baobab status
baobab stop
[[ $(systemctl is-active baobab.service || true) == inactive ]]
baobab start
baobab restart
[[ ! -e /etc/polkit-1/rules.d/49-baobab.rules ]]
visudo -c
if sudo -u baobab -- sudo -n -l -- /usr/bin/systemctl --no-ask-password restart ssh.service >/dev/null 2>&1; then
  echo 'Unexpected permission for another service'; exit 1
fi
if sudo -u baobab -- sudo -n -l -- /usr/bin/systemctl daemon-reload >/dev/null 2>&1; then
  echo 'Unexpected daemon-reload permission'; exit 1
fi
python3 - <<'PY'
import json, time
from pathlib import Path
from urllib.request import Request, urlopen
assert json.loads(Path('/srv/baobab/.baobab/installed-apps.json').read_text())['apps'] == []
deadline = time.monotonic() + 180
while True:
    try:
        with urlopen('http://127.0.0.1:8081/baobab/actuator/health/readiness', timeout=3) as response:
            if json.load(response)['status'] == 'UP': break
    except (OSError, ValueError): pass
    if time.monotonic() > deadline: raise SystemExit('Readiness failed after restart')
    time.sleep(1)
for username in ('admin@baobab.local', 'developer@baobab.local'):
    request = Request('http://127.0.0.1:8081/baobab/api/auth/login',
        json.dumps({'username': username, 'password': 'Baobab-Systemd-Test-20261020!'}).encode(),
        {'Content-Type': 'application/json', 'X-Baobab-Tenant': 'default'})
    with urlopen(request, timeout=15) as response: assert response.status == 200
with urlopen('http://127.0.0.1:8081/baobab/desk-ui/login', timeout=15) as response: assert response.status == 200
print('PASS: systemd install/start/stop/restart, exact sudo restrictions, zero apps, both logins and Desk')
PY
cleanup
owned=false
# Force authorization denial before first startup. Other sudo behavior is real.
fixture=$(mktemp -d /var/tmp/baobab-sudo-denial.XXXXXX)
cat > "$fixture/sudo" <<'STUB'
#!/usr/bin/env bash
if [[ " $* " == *' -n -l '* ]]; then echo 'Synthetic authorization refusal' >&2; exit 1; fi
exec /usr/bin/sudo "$@"
STUB
chmod 755 "$fixture/sudo"
set +e
printf 'h2\nBaobab-Systemd-Test-20261020!\nBaobab-Systemd-Test-20261020!\nBaobab-Systemd-Test-20261020!\nBaobab-Systemd-Test-20261020!\n' |
  PATH="$fixture:$PATH" bash "$installer" "$package" > "$fixture/failure.log" 2>&1
result=$?
set -e
[[ $result != 0 ]]
grep -Fq 'Service authorization precheck failed' "$fixture/failure.log"
grep -Fq 'Failure recovery files:' "$fixture/failure.log"
for path in /srv/baobab /opt/baobab-cli /usr/local/bin/baobab /etc/systemd/system/baobab.service /etc/sudoers.d/baobab-service-control; do
  [[ ! -e "$path" && ! -L "$path" ]] || { echo "Cleanup left $path"; exit 1; }
done
! getent passwd baobab >/dev/null
! getent group baobab >/dev/null
echo "PASS: denied authorization fails before startup and archives all newly created resources; private evidence: $fixture"
