#!/usr/bin/env bash
# The operator's path on a real systemd host: one file for the first deployment, then baobab commands
# for a second site and a release import, checked for isolation and then removed. Run as root on a
# disposable host: it refuses to start if any Baobab state already exists.
set -Eeuo pipefail
[[ $EUID == 0 && $# == 1 ]] || { echo 'Usage (root, disposable host): bash scripts/smoke/linux_systemd_installer_smoke.sh dist/baobab-install.sh'; exit 2; }
# Copy off a Windows mount once, as an operator copies the file to a server.
inputs=$(mktemp -d /var/tmp/baobab-systemd-inputs.XXXXXX)
cp -- "$1" "$inputs/baobab-install.sh"
installer="$inputs/baobab-install.sh"
password='Baobab-Systemd-Test-20261020!'
answers() { printf 'h2\n%s\n%s\n%s\n%s\n' "$password" "$password" "$password" "$password"; }

# site name, account, unit, runtime, CLI home, command, sudoers, port
sites=(
  "default baobab baobab.service /srv/baobab /opt/baobab-cli /usr/local/bin/baobab /etc/sudoers.d/baobab-service-control 8081"
  "acme baobab-acme baobab-acme.service /srv/baobab-acme /opt/baobab-cli-acme /usr/local/bin/baobab-acme /etc/sudoers.d/baobab-acme-service-control 8082"
)
for site in "${sites[@]}"; do
  read -r name account unit runtime cli command sudoers port <<<"$site"
  for path in "$runtime" "$cli" "$command" "/etc/systemd/system/$unit" "$sudoers" "/etc/baobab/sites/$name.json"; do
    [[ ! -e "$path" && ! -L "$path" ]] || { echo "Existing state; refusing test: $path"; exit 1; }
  done
  ! getent passwd "$account" >/dev/null || { echo "Existing account $account; refusing test"; exit 1; }
done
[[ ! -e /var/lib/baobab/release ]] || { echo 'Existing kept release; refusing test: /var/lib/baobab/release'; exit 1; }

installed=()
remove_site() {
  local name account unit runtime cli command sudoers port archive
  read -r name account unit runtime cli command sudoers port <<<"$1"
  systemctl stop "$unit" || return
  ! systemctl is-active --quiet "$unit" || return
  archive=$(mktemp -d "/var/tmp/baobab-systemd-$name.XXXXXX"); chmod 700 "$archive"
  journalctl -u "$unit" -n 150 --no-pager > "$archive/service.log"
  systemctl disable "$unit"
  for path in "/etc/systemd/system/$unit" "$sudoers" "$command" "$runtime" "$cli" "/etc/baobab/sites/$name.json"; do
    [[ ! -L "$path" ]] || { echo "Unexpected symlink; cleanup halted: $path"; return 1; }
    # Named after the full path: /srv/baobab and /usr/local/bin/baobab share a basename.
    [[ ! -e "$path" ]] || mv -- "$path" "$archive/${path//\//_}"
  done
  systemctl daemon-reload
  userdel "$account"
  if getent group "$account" >/dev/null; then groupdel "$account"; fi
  echo "Synthetic evidence for $name: $archive"
}
cleanup() {
  local site
  for site in "${installed[@]}"; do remove_site "$site" || true; done
  installed=()
  [[ ! -d /var/lib/baobab/release ]] || mv -- /var/lib/baobab/release "$(mktemp -d /var/tmp/baobab-release-kept.XXXXXX)/release"
}
trap cleanup EXIT

bash "$installer" --check
answers | bash "$installer"
installed+=("${sites[0]}")
[[ -f /var/lib/baobab/release/deploy/install-runtime.sh ]] || { echo 'The first installation did not keep its release'; exit 1; }

# Everything after the first deployment is a baobab command.
answers | baobab site add acme --port 8082
installed+=("${sites[1]}")
if answers | baobab site add acme --port 8083 >/dev/null 2>&1; then echo 'Duplicate site name accepted'; exit 1; fi
if answers | baobab site add other --port 8082 >/dev/null 2>&1; then echo 'Duplicate port accepted'; exit 1; fi
if sudo -u baobab -- /usr/local/bin/baobab site add other --port 8084 </dev/null >/dev/null 2>&1; then
  echo 'A site account could add a site'; exit 1
fi

baobab --version
# Capture first: grep -q stops reading early, which under pipefail would fail the listing itself.
listing=$(baobab site list)
echo "$listing"
grep -Eq '^acme +ready +127\.0\.0\.1:8082/baobab +baobab-acme\.service' <<<"$listing"
grep -Eq '^default +ready +127\.0\.0\.1:8081/baobab +baobab\.service' <<<"$listing"
imported=$(baobab release import "$installer")
echo "$imported"
grep -Fq 'CLI updated for: default, acme' <<<"$imported" || grep -Fq 'CLI updated for: acme, default' <<<"$imported"
baobab-acme stop
[[ $(systemctl is-active baobab-acme.service || true) == inactive ]]
[[ $(systemctl is-active baobab.service) == active ]]
baobab-acme start
visudo -c
# Each site's account may control its own unit and nothing else, and cannot read the other site.
for pair in "baobab baobab-acme.service" "baobab-acme baobab.service" "baobab-acme ssh.service"; do
  read -r account other <<<"$pair"
  if sudo -u "$account" -- sudo -n -l -- /usr/bin/systemctl --no-ask-password restart "$other" >/dev/null 2>&1; then
    echo "Unexpected permission: $account may restart $other"; exit 1
  fi
done
if sudo -u baobab-acme -- cat /srv/baobab/.baobab/production.properties >/dev/null 2>&1; then
  echo 'Site acme can read the default site configuration'; exit 1
fi
if sudo -u baobab -- cat /srv/baobab-acme/.baobab/config/secrets.json >/dev/null 2>&1; then
  echo 'The default site can read site acme secrets'; exit 1
fi
python3 - "$password" <<'PY'
import json, sys, time
from urllib.request import Request, urlopen
password = sys.argv[1]
for port in (8081, 8082):
    deadline = time.monotonic() + 180
    while True:
        try:
            with urlopen(f'http://127.0.0.1:{port}/baobab/actuator/health/readiness', timeout=3) as response:
                if json.load(response)['status'] == 'UP': break
        except (OSError, ValueError): pass
        if time.monotonic() > deadline: raise SystemExit(f'Site on {port} did not become ready')
        time.sleep(1)
    request = Request(f'http://127.0.0.1:{port}/baobab/api/auth/login',
        json.dumps({'username': 'admin@baobab.local', 'password': password}).encode(),
        {'Content-Type': 'application/json', 'X-Baobab-Tenant': 'default'})
    with urlopen(request, timeout=15) as response: assert response.status == 200
    with urlopen(f'http://127.0.0.1:{port}/baobab/desk-ui/login', timeout=15) as response: assert response.status == 200
print('PASS: one file deployed the first site; baobab site add, site list and release import ran the rest; '
      'the two sites are isolated, each with its own account, unit, sudo rule, port and login')
PY
cleanup

# Force an authorization refusal before first startup: everything created is archived again.
fixture=$(mktemp -d /var/tmp/baobab-sudo-denial.XXXXXX)
cat > "$fixture/sudo" <<'STUB'
#!/usr/bin/env bash
if [[ " $* " == *' -n -l '* ]]; then echo 'Synthetic authorization refusal' >&2; exit 1; fi
exec /usr/bin/sudo "$@"
STUB
chmod 755 "$fixture/sudo"
set +e
answers | PATH="$fixture:$PATH" bash "$installer" > "$fixture/failure.log" 2>&1
result=$?
set -e
[[ $result != 0 ]]
grep -Fq 'Service authorization precheck failed' "$fixture/failure.log"
grep -Fq 'Failure recovery files:' "$fixture/failure.log"
for path in /srv/baobab /opt/baobab-cli /usr/local/bin/baobab /etc/systemd/system/baobab.service /etc/sudoers.d/baobab-service-control /etc/baobab/sites/default.json /var/lib/baobab/release; do
  [[ ! -e "$path" && ! -L "$path" ]] || { echo "Cleanup left $path"; exit 1; }
done
! getent passwd baobab >/dev/null
echo "PASS: a refused authorization stops before startup and archives everything it created; evidence: $fixture"
