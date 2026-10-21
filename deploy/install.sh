#!/usr/bin/env bash
# Fresh, compiled-only Linux deployment. Never upgrades or overwrites an existing runtime.
set -Eeuo pipefail
umask 077
fail() { printf '%s\n' "Setup failed: $*" >&2; exit 1; }
install_owner=$BASHPID
created_user=false; created_cli=false; created_runtime=false
created_entry=false; created_unit=false; created_sudoers=false
complete=false
rollback() {
  local result=$?
  [[ $BASHPID == "$install_owner" ]] || return "$result"
  trap - EXIT ERR INT TERM
  if ((result == 0)) || $complete; then return; fi
  if ! $created_user && ! $created_cli && ! $created_runtime && ! $created_entry && ! $created_unit && ! $created_sudoers; then
    printf 'Preflight failed; no installation resources were created.\n' >&2; return
  fi
  set +e
  printf '\nInstallation failed; cleaning only resources created by this attempt.\n' >&2
  local archive
  archive=$(mktemp -d "${TMPDIR:-/var/tmp}/baobab-install-failed.XXXXXX")
  if [[ ! -d "$archive" ]]; then
    printf 'Cannot create a recovery archive; resources retained for safety.\n' >&2; return
  fi
  chmod 700 "$archive"
  if $created_unit; then
    systemctl stop baobab.service || { printf 'Service stop failed; resources retained for safety.\n' >&2; return; }
    if systemctl is-active --quiet baobab.service; then
      printf 'Service did not stop; cleanup halted. Inspect baobab.service.\n' >&2; return
    fi
    journalctl -u baobab.service -n 150 --no-pager > "$archive/service.log" 2>/dev/null
    systemctl disable baobab.service >/dev/null 2>&1
    mv -- /etc/systemd/system/baobab.service "$archive/baobab.service"
    systemctl daemon-reload
    systemctl reset-failed baobab.service >/dev/null 2>&1
  elif $created_runtime && [[ -x "$cli_home/venv/bin/baobab" ]]; then
    "$cli_home/venv/bin/baobab" release stop --target "$prefix"
    if [[ -f "$prefix/.baobab/state/engine.json" ]]; then
      printf 'Tracked process remains; cleanup halted for safety.\n' >&2; return
    fi
  fi
  $created_sudoers && mv -- /etc/sudoers.d/baobab-service-control "$archive/baobab-service-control.sudoers"
  $created_entry && [[ -f "$entry" && ! -L "$entry" ]] && mv -- "$entry" "$archive/baobab-command"
  # Paths were resolved, checked absent, and marked owned before creation.
  # Move rather than delete: even a failed boot may have written an H2 database.
  $created_runtime && [[ -d "$prefix" && ! -L "$prefix" ]] && mv -- "$prefix" "$archive/runtime"
  $created_cli && [[ -d "$cli_home" && ! -L "$cli_home" ]] && mv -- "$cli_home" "$archive/cli"
  if { $created_runtime && [[ -e "$prefix" ]]; } || { $created_cli && [[ -e "$cli_home" ]]; }; then
    printf 'Archiving was incomplete; account retained. Recovery directory: %s\n' "$archive" >&2; return
  fi
  if { $created_sudoers && [[ -e /etc/sudoers.d/baobab-service-control || -L /etc/sudoers.d/baobab-service-control ]]; } ||
     { $created_unit && [[ -e /etc/systemd/system/baobab.service || -L /etc/systemd/system/baobab.service ]]; } ||
     { $created_entry && [[ -e "$entry" || -L "$entry" ]]; }; then
    printf 'Service/launcher archiving was incomplete; account retained. Recovery directory: %s\n' "$archive" >&2; return
  fi
  if $created_user; then
    if userdel baobab; then
      getent group baobab >/dev/null && groupdel baobab
    else printf 'Service account could not be removed; inspect it before retrying.\n' >&2; fi
  fi
  printf 'Failure recovery files: %s (private; may contain credentials).\n' "$archive" >&2
  printf 'PostgreSQL databases/users, OS packages and existing Nginx were not removed or reverted.\n' >&2
}
trap rollback EXIT
trap 'printf "Failure at installer line %s.\n" "$LINENO" >&2' ERR
trap 'exit 130' INT
trap 'exit 143' TERM
release_dir=$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")/.." && pwd -P)
prefix=/srv/baobab
cli_home=/opt/baobab-cli
entry=/usr/local/bin/baobab
user_mode=false
check_only=false
while (($#)); do
  case "$1" in
    --release-dir) release_dir=$(realpath -- "$2"); shift 2;;
    --prefix) prefix=$(realpath -m -- "$2"); shift 2;;
    --user) user_mode=true; shift;;
    --check) check_only=true; shift;;
    --help) echo 'Usage: bash deploy/install.sh [--release-dir DIR] [--prefix DIR] [--user] [--check]'; exit 0;;
    *) fail "Unknown option: $1";;
  esac
done
[[ "$prefix" != / && "$prefix" != /home && "$prefix" != "$HOME" ]] || fail 'Choose a dedicated runtime directory.'
[[ "$prefix" =~ ^/[a-zA-Z0-9_./-]+$ ]] || fail 'Runtime path must use letters, numbers, dots, slashes, hyphens or underscores.'
if $user_mode; then
  [[ "$prefix" != /srv/baobab ]] || fail '--user requires --prefix pointing to your own new directory.'
  cli_home="${prefix}-cli"; entry="$cli_home/bin/baobab"
else
  [[ $EUID == 0 ]] || fail 'Run with sudo, or use --user --prefix /your/new/runtime.'
fi
[[ ! -e "$prefix" && ! -L "$prefix" && ! -e "$cli_home" && ! -L "$cli_home" && ! -e "$entry" && ! -L "$entry" ]] || fail 'Fresh installs only: existing resources were not touched. For the known never-booted 20261009 failure see --retire-failed-20261009 on the companion installer, not a blind reinstall.'
for artifact in server-release.zip SHA256SUMS; do
  [[ -f "$release_dir/$artifact" ]] || fail "Missing release artifact $artifact"
done
mapfile -t wheels < <(find "$release_dir/cli" -maxdepth 1 -name 'baobab_cli-*.whl' -type f)
[[ ${#wheels[@]} == 1 ]] || fail 'Expected exactly one bundled CLI wheel.'
(cd "$release_dir" && sha256sum --strict --check SHA256SUMS) || fail 'Release checksum validation failed.'
missing=false
check_command() {
  if command -v "$1" >/dev/null; then printf '[OK] %s\n' "$1";
  else printf '[MISSING] %s — %s\n' "$1" "$2"; missing=true; fi
}
for command in python3 java htpasswd sha256sum realpath find readlink mktemp mv chmod; do
  check_command "$command" 'Install this prerequisite using your OS package manager.'
done
if command -v python3 >/dev/null && python3 -c 'import sys,ensurepip,venv; assert sys.version_info >= (3,10)' >/dev/null 2>&1; then
  printf '[OK] Python 3.10+ with venv/ensurepip\n'
else printf '[MISSING] Python 3.10+ and python3-venv\n'; missing=true; fi
if command -v java >/dev/null && python3 -c 'import subprocess,re; p=subprocess.run(["java","-version"],capture_output=True,text=True); m=re.search(r"(?:openjdk|java) version \"(\d+)",p.stderr+p.stdout); assert p.returncode == 0 and m and int(m.group(1)) >= 17' >/dev/null 2>&1; then
  printf '[OK] Java 17+\n'
else printf '[MISSING] Java 17+ — install a JRE/JDK before retrying.\n'; missing=true; fi
if ! $user_mode; then
  for command in sudo visudo systemctl useradd userdel groupdel getent journalctl; do check_command "$command" 'Install sudo/systemd prerequisites.'; done
fi
if $missing; then
  printf 'Ubuntu/Debian example (run yourself after reviewing):\nsudo apt-get install python3 python3-venv openjdk-17-jre-headless apache2-utils sudo\n'
  fail 'Install missing prerequisites first, then rerun. No OS packages were installed.'
fi
python3 -c 'import sys; assert sys.version_info >= (3,10), "Python 3.10+ required"'
python3 -c 'import subprocess,re; output=subprocess.run(["java","-version"],capture_output=True,text=True,check=True).stderr; version=re.search(r"version \"(\d+)", output); assert version and int(version.group(1)) >= 17, "Java 17+ required"; print(output.splitlines()[0])'
if ! $user_mode; then
  systemctl show-environment >/dev/null || fail 'A running systemd host is required; use --user for a CLI-managed runtime.'
  [[ $(systemctl show baobab.service --property=LoadState --value) == not-found ]] || fail 'An existing systemd unit named baobab.service is already registered; not adopted.'
  ! getent passwd baobab >/dev/null || fail 'Existing baobab account is not adopted or removed.'
  ! getent group baobab >/dev/null || fail 'Existing baobab group is not adopted or removed.'
  [[ ! -e /etc/systemd/system/baobab.service && ! -L /etc/systemd/system/baobab.service ]] || fail 'Existing unit will not be overwritten.'
  [[ ! -e /etc/polkit-1/rules.d/49-baobab.rules && ! -L /etc/polkit-1/rules.d/49-baobab.rules ]] || fail 'Existing polkit rule will not be overwritten.'
  [[ ! -e /etc/sudoers.d/baobab-service-control && ! -L /etc/sudoers.d/baobab-service-control ]] || fail 'Existing service sudo authorization will not be overwritten.'
  [[ -x /usr/bin/systemctl && -d /etc/sudoers.d && ! -L /etc/sudoers.d ]] || fail 'Expected /usr/bin/systemctl and a regular /etc/sudoers.d directory.'
  visudo -c >/dev/null || fail 'Existing sudo configuration is invalid; ask your administrator to repair it.'
fi
python3 -c 'import socket; s=socket.socket(); s.bind(("127.0.0.1",8081)); s.close()' || fail 'Loopback port 8081 is occupied; stop the conflicting service or select a separate deployment.'
printf '[OK] Port 8081 available; release checksums passed\n'
$check_only && { complete=true; echo 'Preflight passed. Database authentication is checked after selecting PostgreSQL during install.'; exit 0; }
read -r -p 'Database: persistent local H2 or existing PostgreSQL? [h2/postgres; default h2] ' database
database=${database:-h2}
case "$database" in
 h2) jdbc="jdbc:h2:file:$prefix/.baobab/data/baobab;MODE=PostgreSQL;DB_CLOSE_ON_EXIT=FALSE"; db_user=sa; db_password=''; driver=org.h2.Driver;;
 postgres)
  read -r -p 'PostgreSQL host [127.0.0.1]: ' db_host; db_host=${db_host:-127.0.0.1}
  read -r -p 'PostgreSQL port [5432]: ' db_port; db_port=${db_port:-5432}
  read -r -p 'Existing dedicated database [baobab]: ' db_name; db_name=${db_name:-baobab}
  read -r -p 'Database user [baobab]: ' db_user; db_user=${db_user:-baobab}
  read -r -s -p 'Database password: ' db_password; printf '\n'
  [[ "$db_host" =~ ^[a-zA-Z0-9.-]+$ && "$db_port" =~ ^[0-9]+$ && "$db_name" =~ ^[a-zA-Z0-9_]+$ && "$db_user" =~ ^[a-zA-Z0-9_]+$ ]] || fail 'Invalid PostgreSQL settings.'
  for command in psql pg_dump pg_restore; do
    check_command "$command" 'Install PostgreSQL client tools yourself; a local server is not required for a remote DB.'
  done
  $missing && fail 'Install the reported PostgreSQL client prerequisites first; no local installation was created.'
  PGPASSWORD="$db_password" PGCONNECT_TIMEOUT=5 psql -X -w -h "$db_host" -p "$db_port" -U "$db_user" -d "$db_name" -Atqc 'SELECT 1' >/dev/null || fail 'PostgreSQL connection/authentication check failed; no local installation was created.'
  existing_objects=$(PGPASSWORD="$db_password" PGCONNECT_TIMEOUT=5 psql -X -w -h "$db_host" -p "$db_port" -U "$db_user" -d "$db_name" -Atqc "SELECT count(*) FROM pg_class c JOIN pg_namespace n ON n.oid=c.relnamespace WHERE n.nspname NOT IN ('pg_catalog','information_schema') AND n.nspname NOT LIKE 'pg_%' AND c.relkind IN ('r','p','v','m','S')")
  [[ "$existing_objects" == 0 ]] || fail 'Fresh install requires an empty dedicated PostgreSQL database. Existing data was not modified; use migration/recovery for an existing installation.'
  printf '[OK] PostgreSQL endpoint and authentication\n'
  jdbc="jdbc:postgresql://$db_host:$db_port/$db_name"; driver=org.postgresql.Driver;;
 *) fail 'Choose h2 or postgres.';;
esac
password_hash() {
  local password confirm bytes
  read -r -s -p "$1 password (12-72 UTF-8 bytes): " password; printf '\n' >&2
  read -r -s -p 'Confirm password: ' confirm; printf '\n' >&2
  bytes=$(printf '%s' "$password" | wc -c)
  [[ "$password" == "$confirm" && $bytes -ge 12 && $bytes -le 72 ]] || fail 'Password confirmation or length failed.'
  printf '%s\n' "$password" | htpasswd -niBC 12 '' | tr -d '\r\n' | cut -c 2-
}
admin_hash=$(password_hash 'admin@baobab.local')
test_hash=$(password_hash 'developer@baobab.local (editable test user)')
if ! $user_mode; then
  ! getent passwd baobab >/dev/null || fail 'The baobab OS user already exists; review it manually rather than reusing an unknown account.'
  [[ ! -e /etc/systemd/system/baobab.service ]] || fail 'Existing baobab.service will not be overwritten.'
  useradd --system --user-group --home-dir "$prefix" --shell /usr/sbin/nologin baobab
  created_user=true
fi
created_cli=true
mkdir -p "$cli_home" "$(dirname "$entry")"
python3 -m venv "$cli_home/venv"
"$cli_home/venv/bin/python" -m pip install "${wheels[0]}"
cli="$cli_home/venv/bin/baobab"
"$cli" --version
created_runtime=true
"$cli" release setup "$release_dir/server-release.zip" --target "$prefix"
mkdir -p "$prefix/.baobab/config" "$prefix/.baobab/data"
printf '{"admin":"%s","test":"%s"}\n' "$admin_hash" "$test_hash" > "$prefix/.baobab/config/local-bootstrap.json"
# stdin, not argv or a shell-evaluated environment file, carries the database secret.
printf '%s' "$db_password" | python3 -c 'import sys,json; from pathlib import Path; Path(sys.argv[1]).write_text(json.dumps({"BAOBAB_DB_PASSWORD":sys.stdin.read()}))' "$prefix/.baobab/config/secrets.json"
unset db_password admin_hash test_hash
cat > "$prefix/.baobab/production.properties" <<EOF
spring.profiles.active=production
spring.datasource.url=$jdbc
spring.datasource.username=$db_user
spring.datasource.password=\${BAOBAB_DB_PASSWORD}
spring.datasource.driver-class-name=$driver
baobab.datasource.url=$jdbc
baobab.datasource.username=$db_user
baobab.datasource.password=\${BAOBAB_DB_PASSWORD}
baobab.datasource.driver-class-name=$driver
server.address=127.0.0.1
server.port=8081
server.servlet.context-path=/baobab
server.shutdown=graceful
spring.lifecycle.timeout-per-shutdown-phase=45s
baobab.security.authentication.local.enabled=true
baobab.security.authentication.local.bootstrap-file=$prefix/.baobab/config/local-bootstrap.json
baobab.security.sessions.storage=jdbc
baobab.security.login-rate-limit.storage=jdbc
baobab.security.seed-demo-users=false
baobab.security.development-actor-auth-enabled=false
baobab.runtime.mode=live
baobab.runtime.allow-core-document-authoring=false
spring.h2.console.enabled=false
EOF
cat > "$cli_home/launch.py" <<'PY'
import json, os, sys
from pathlib import Path
root = Path(sys.argv[1])
environment = dict(os.environ)
environment.update(json.loads((root / '.baobab/config/secrets.json').read_text()))
os.chdir(root)
command = sys.argv[2:]
os.execvpe(command[0], command, environment)
PY
created_entry=true
if $user_mode; then
  printf '#!/usr/bin/env bash\nexec "%s/venv/bin/python" "%s/launch.py" "%s" "%s/venv/bin/baobab" "$@"\n' "$cli_home" "$cli_home" "$prefix" "$cli_home" > "$entry"
else
  printf '#!/usr/bin/env bash\nexec sudo -u baobab -- "%s/venv/bin/python" "%s/launch.py" "%s" "%s/venv/bin/baobab" "$@"\n' "$cli_home" "$cli_home" "$prefix" "$cli_home" > "$entry"
fi
chmod 755 "$cli_home" "$cli_home/launch.py" "$entry"
if ! $user_mode; then chmod -R a+rX "$cli_home"; fi
chmod 600 "$prefix/.baobab/config/"*.json "$prefix/.baobab/production.properties"
cat > "$prefix/.baobab/config/nginx-baobab.locations.conf" <<'NGINX'
# Include inside your existing server {}. Prefix is preserved; no trailing slash on proxy_pass.
location = /baobab { return 308 /baobab/; }
location /baobab/ {
    proxy_pass http://127.0.0.1:8081;
    proxy_http_version 1.1;
    proxy_set_header Host $http_host;
    proxy_set_header X-Forwarded-Proto $scheme;
    proxy_set_header X-Forwarded-For $remote_addr;
    proxy_set_header Upgrade $http_upgrade;
    proxy_set_header Connection "upgrade";
    client_max_body_size 25m;
    proxy_read_timeout 120s;
}
NGINX
if ! $user_mode; then
  java_bin=$(readlink -f "$(command -v java)")
  created_unit=true
  cat > /etc/systemd/system/baobab.service <<EOF
[Unit]
Description=Baobab compiled runtime
After=network-online.target
[Service]
User=baobab
Group=baobab
WorkingDirectory=$prefix
ExecStart=$cli_home/venv/bin/python $cli_home/launch.py $prefix $java_bin -Dbaobab.bootstrap.workspaceRoot=$prefix -jar $prefix/runtime/server.jar --spring.config.additional-location=file:$prefix/.baobab/production.properties --baobab.runtime.mode=live --baobab.runtime.allow-core-document-authoring=false --baobab.security.development-actor-auth-enabled=false --baobab.security.seed-demo-users=false --spring.h2.console.enabled=false
Restart=on-failure
SuccessExitStatus=143
TimeoutStopSec=60
UMask=0027
NoNewPrivileges=true
PrivateTmp=true
[Install]
WantedBy=multi-user.target
EOF
  # Exact commands only: compatible with legacy Polkit hosts, without granting
  # a shell, arbitrary units, daemon-reload, enable, or editable root helpers.
  created_sudoers=true
  cat > /etc/sudoers.d/baobab-service-control <<'SUDOERS'
baobab ALL=(root) NOPASSWD: /usr/bin/systemctl --no-ask-password start baobab.service, /usr/bin/systemctl --no-ask-password stop baobab.service, /usr/bin/systemctl --no-ask-password restart baobab.service
SUDOERS
  chmod 440 /etc/sudoers.d/baobab-service-control
  chmod 644 /etc/systemd/system/baobab.service
  visudo -c >/dev/null || fail 'Service sudo authorization failed validation.'
  chown -R baobab:baobab "$prefix"
  chmod 750 "$prefix"
  systemctl daemon-reload
  for action in start stop restart; do
    sudo -u baobab -- sudo -n -l -- /usr/bin/systemctl --no-ask-password "$action" baobab.service >/dev/null || fail 'Service authorization precheck failed; no interactive login will be attempted.'
  done
  "$entry" runtime configure --target "$prefix" --manager systemd --service baobab.service --service-sudo --port 8081 --context-path /baobab
  systemctl enable baobab.service
else
  "$entry" runtime configure --target "$prefix" --manager cli --port 8081 --context-path /baobab
fi
"$entry" start --target "$prefix"
python3 - <<'PY'
import json,time
from urllib.request import urlopen
deadline = time.monotonic() + 180
while time.monotonic() < deadline:
    try:
        with urlopen('http://127.0.0.1:8081/baobab/actuator/health/readiness', timeout=3) as response:
            if json.load(response).get('status') == 'UP': break
    except (OSError, ValueError): pass
    time.sleep(1)
else:
    raise SystemExit('Readiness failed; inspect baobab logs before retrying.')
PY
"$entry" release status --target "$prefix"
complete=true
printf '\nReady: http://127.0.0.1:8081/baobab/desk-ui/login\nCommands: cd %s && baobab status\n' "$prefix"
printf 'Framework installed with no custom apps. Install trusted apps separately through baobab app management.\n'
$user_mode && printf 'Add %s to PATH for this user.\n' "$(dirname "$entry")"
printf 'Nginx: include %s/.baobab/config/nginx-baobab.locations.conf inside your existing server block; nginx -t before reload. Existing Nginx settings were not changed. Use HTTPS before exposing passwords beyond loopback.\n' "$prefix"
