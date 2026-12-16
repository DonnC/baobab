#!/usr/bin/env bash
# Fresh, compiled-only Linux deployment. Never upgrades or overwrites an existing runtime.
# --site NAME installs an additional, fully separate site: its own OS account, service, runtime,
# database and port, so sites on one server share nothing but the machine.
# --replace first removes every Baobab installation on this server, with its data, then installs fresh.
set -Eeuo pipefail
umask 077
fail() { printf '%s\n' "Setup failed: $*" >&2; exit 1; }
install_owner=$BASHPID
created_user=false; created_cli=false; created_runtime=false
created_entry=false; created_unit=false; created_sudoers=false; created_registration=false
complete=false
removing_existing=false
rollback() {
  local result=$?
  [[ $BASHPID == "$install_owner" ]] || return "$result"
  trap - EXIT ERR INT TERM
  if ((result == 0)) || $complete; then return; fi
  if ! $created_user && ! $created_cli && ! $created_runtime && ! $created_entry && ! $created_unit && ! $created_sudoers; then
    if $removing_existing; then
      printf 'Failed while removing the old installation. Run the installer with --replace again to finish.\n' >&2
    else printf 'Preflight failed; no installation resources were created.\n' >&2; fi
    return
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
    systemctl stop "$unit" || { printf 'Service stop failed; resources retained for safety.\n' >&2; return; }
    if systemctl is-active --quiet "$unit"; then
      printf 'Service did not stop; cleanup halted. Inspect %s.\n' "$unit" >&2; return
    fi
    journalctl -u "$unit" -n 150 --no-pager > "$archive/service.log" 2>/dev/null
    systemctl disable "$unit" >/dev/null 2>&1
    mv -- "/etc/systemd/system/$unit" "$archive/$unit"
    systemctl daemon-reload
    systemctl reset-failed "$unit" >/dev/null 2>&1
  elif $created_runtime && [[ -x "$cli_home/venv/bin/baobab" ]]; then
    "$cli_home/venv/bin/baobab" stop --target "$prefix"
    if [[ -f "$prefix/.baobab/state/engine.json" ]]; then
      printf 'Tracked process remains; cleanup halted for safety.\n' >&2; return
    fi
  fi
  $created_sudoers && mv -- "$sudoers" "$archive/$(basename "$sudoers").sudoers"
  $created_registration && [[ -f "$registration" ]] && mv -- "$registration" "$archive/site.json"
  $created_entry && [[ -f "$entry" && ! -L "$entry" ]] && mv -- "$entry" "$archive/baobab-command"
  # Paths were resolved, checked absent, and marked owned before creation.
  # Move rather than delete: even a failed boot may have written an H2 database.
  $created_runtime && [[ -d "$prefix" && ! -L "$prefix" ]] && mv -- "$prefix" "$archive/runtime"
  $created_cli && [[ -d "$cli_home" && ! -L "$cli_home" ]] && mv -- "$cli_home" "$archive/cli"
  if { $created_runtime && [[ -e "$prefix" ]]; } || { $created_cli && [[ -e "$cli_home" ]]; }; then
    printf 'Archiving was incomplete; account retained. Recovery directory: %s\n' "$archive" >&2; return
  fi
  if { $created_sudoers && [[ -e "$sudoers" || -L "$sudoers" ]]; } ||
     { $created_unit && [[ -e "/etc/systemd/system/$unit" || -L "/etc/systemd/system/$unit" ]]; } ||
     { $created_entry && [[ -e "$entry" || -L "$entry" ]]; }; then
    printf 'Service/launcher archiving was incomplete; account retained. Recovery directory: %s\n' "$archive" >&2; return
  fi
  if $created_user; then
    if userdel "$account"; then
      getent group "$account" >/dev/null && groupdel "$account"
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
prefix=''
site=''
port=''
context_path=/baobab
user_mode=false
check_only=false
replace=false
while (($#)); do
  case "$1" in
    --release-dir) release_dir=$(realpath -- "$2"); shift 2;;
    --prefix) prefix=$(realpath -m -- "$2"); shift 2;;
    --site) site=$2; shift 2;;
    --port) port=$2; shift 2;;
    --context-path) context_path=$2; shift 2;;
    --user) user_mode=true; shift;;
    --check) check_only=true; shift;;
    --replace) replace=true; shift;;
    --help) echo 'Run through baobab-install.sh, which checks the release first: sudo bash baobab-install.sh --help'; exit 0;;
    *) fail "Unknown option: $1";;
  esac
done
if [[ -n "$site" ]]; then
  [[ "$site" =~ ^[a-z][a-z0-9-]{1,30}$ && "$site" != default ]] || fail 'Site names use 2-31 lowercase letters, digits or hyphens, start with a letter, and are not "default".'
  [[ -n "$port" ]] || fail '--site needs its own --port; each site listens on a separate loopback port.'
  account="baobab-$site"; unit="baobab-$site.service"; sudoers="/etc/sudoers.d/baobab-$site-service-control"
  cli_home="/opt/baobab-cli-$site"; entry="/usr/local/bin/baobab-$site"; prefix=${prefix:-/srv/baobab-$site}
  site_name=$site
else
  account=baobab; unit=baobab.service; sudoers=/etc/sudoers.d/baobab-service-control
  cli_home=/opt/baobab-cli; entry=/usr/local/bin/baobab; prefix=${prefix:-/srv/baobab}; port=${port:-8081}
  site_name=default
fi
if $replace && { [[ -n "$site" ]] || $user_mode; }; then
  fail '--replace removes every Baobab installation on this server and installs the main site; run it without --site or --user.'
fi
[[ "$port" =~ ^[0-9]+$ ]] && ((port >= 1024 && port <= 65535)) || fail 'Choose a port between 1024 and 65535.'
[[ "$context_path" =~ ^/[a-z0-9][a-z0-9/-]*$ && "$context_path" != */ ]] || fail 'The context path is like /baobab: lowercase letters, digits, hyphens and slashes, no trailing slash.'
if $user_mode; then registry=${XDG_CONFIG_HOME:-$HOME/.config}/baobab/sites; else registry=/etc/baobab/sites; fi
registration="$registry/$site_name.json"
[[ "$prefix" != / && "$prefix" != /home && "$prefix" != "$HOME" ]] || fail 'Choose a dedicated runtime directory.'
[[ "$prefix" =~ ^/[a-zA-Z0-9_./-]+$ ]] || fail 'Runtime path must use letters, numbers, dots, slashes, hyphens or underscores.'
if $user_mode; then
  [[ "$prefix" != /srv/baobab* ]] || fail '--user requires --prefix pointing to your own new directory.'
  cli_home="${prefix}-cli"; entry="$cli_home/bin/baobab"
else
  [[ $EUID == 0 ]] || fail 'Run with sudo, or use --user --prefix /your/new/runtime.'
fi
if ! $replace; then
  [[ ! -e "$prefix" && ! -L "$prefix" && ! -e "$cli_home" && ! -L "$cli_home" && ! -e "$entry" && ! -L "$entry" ]] || fail 'Fresh installs only: existing resources were not touched. To remove the old installation and its data and install fresh, add --replace. To keep its data, use the guarded upgrade process.'
  [[ ! -e "$registration" ]] || fail "A site named $site_name is already registered in $registry; choose another name."
fi
# Sites must not share a port or a database: that would make them one deployment, not two.
site_values() { python3 - "$registry" "$1" <<'PY'
import json, sys
from pathlib import Path
for path in sorted(Path(sys.argv[1]).glob('*.json')) if Path(sys.argv[1]).is_dir() else []:
    print(json.loads(path.read_text()).get(sys.argv[2], ''))
PY
}
# --replace removes the registered sites, so their ports and databases are free again.
if ! $replace && site_values port | grep -qx "$port"; then fail "Port $port belongs to another registered site."; fi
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
if command -v java >/dev/null && python3 -c 'import subprocess,re; p=subprocess.run(["java","-version"],capture_output=True,text=True); m=re.search(r"(?:openjdk|java) version \"(\d+)",p.stderr+p.stdout); assert p.returncode == 0 and m and int(m.group(1)) >= 25' >/dev/null 2>&1; then
  printf '[OK] Java 25+\n'
else printf '[MISSING] Java 25+ — install a JRE/JDK before retrying.\n'; missing=true; fi
if ! $user_mode; then
  for command in sudo visudo systemctl useradd userdel groupdel getent journalctl $($replace && echo pkill pgrep); do check_command "$command" 'Install sudo/systemd prerequisites.'; done
fi
if $missing; then
  printf 'Ubuntu/Debian example (run yourself after reviewing):\nsudo apt-get install python3 python3-venv openjdk-25-jre-headless apache2-utils sudo\n'
  fail 'Install missing prerequisites first, then rerun. No OS packages were installed.'
fi
python3 -c 'import sys; assert sys.version_info >= (3,10), "Python 3.10+ required"'
python3 -c 'import subprocess,re; output=subprocess.run(["java","-version"],capture_output=True,text=True,check=True).stderr; version=re.search(r"version \"(\d+)", output); assert version and int(version.group(1)) >= 25, "Java 25+ required"; print(output.splitlines()[0])'
if ! $user_mode; then
  systemctl show-environment >/dev/null || fail 'A running systemd host is required; use --user for a CLI-managed runtime.'
  if ! $replace; then
    [[ $(systemctl show "$unit" --property=LoadState --value) == not-found ]] || fail "An existing systemd unit named $unit is already registered; not adopted. Add --replace to remove the old installation."
    ! getent passwd "$account" >/dev/null || fail "Existing $account account is not adopted or removed. Add --replace to remove the old installation."
    ! getent group "$account" >/dev/null || fail "Existing $account group is not adopted or removed."
    [[ ! -e "/etc/systemd/system/$unit" && ! -L "/etc/systemd/system/$unit" ]] || fail 'Existing unit will not be overwritten.'
    [[ ! -e /etc/polkit-1/rules.d/49-baobab.rules && ! -L /etc/polkit-1/rules.d/49-baobab.rules ]] || fail 'Existing polkit rule will not be overwritten. Add --replace to remove the old installation.'
    [[ ! -e "$sudoers" && ! -L "$sudoers" ]] || fail 'Existing service sudo authorization will not be overwritten.'
  fi
  [[ -x /usr/bin/systemctl && -d /etc/sudoers.d && ! -L /etc/sudoers.d ]] || fail 'Expected /usr/bin/systemctl and a regular /etc/sudoers.d directory.'
  visudo -c >/dev/null || fail 'Existing sudo configuration is invalid; ask your administrator to repair it.'
fi
port_free() { python3 -c 'import socket,sys; s=socket.socket(); s.bind(("127.0.0.1",int(sys.argv[1]))); s.close()' "$port" 2>/dev/null; }
if $replace; then
  existing_units=(); existing_accounts=(); existing_paths=()
  existing=$(python3 "$release_dir/deploy/existing-install.py") || fail 'Could not inspect this server for an existing installation; nothing was removed.'
  while IFS=$'\t' read -r kind value; do
    case "$kind" in
      unit) existing_units+=("$value");; account) existing_accounts+=("$value");; path) existing_paths+=("$value");;
    esac
  done <<< "$existing"
  for value in "${existing_paths[@]}"; do
    [[ "$release_dir" != "$value" && "$release_dir" != "$value"/* ]] || fail "The release being installed is inside $value, which --replace removes. Run the baobab-install.sh file instead."
  done
  if ((${#existing_units[@]} + ${#existing_accounts[@]} + ${#existing_paths[@]})); then
    printf '\nExisting Baobab installation, removed completely with its data:\n'
    for value in "${existing_units[@]}"; do printf '  service  %s\n' "$value"; done
    for value in "${existing_accounts[@]}"; do printf '  account  %s\n' "$value"; done
    for value in "${existing_paths[@]}"; do printf '  path     %s\n' "$value"; done
  else
    printf '[OK] No existing Baobab installation on this server\n'
  fi
  printf '[OK] Release checksums passed\n'
else
  port_free || fail "Loopback port $port is occupied; choose another --port."
  printf '[OK] Port %s available; release checksums passed\n' "$port"
fi
if $check_only; then
  complete=true
  if $replace; then echo 'Preflight passed. Run again without --check to remove what is listed and install fresh.'
  else echo 'Preflight passed. Database authentication is checked after selecting PostgreSQL during install.'; fi
  exit 0
fi
replace_confirmed=false
confirm_replace() {
  $replace_confirmed && return
  read -r -p "$1 Type replace to continue: " answer
  [[ "$answer" == replace ]] || fail 'Nothing was removed.'
  replace_confirmed=true
}
if $replace && ((${#existing_units[@]} + ${#existing_accounts[@]} + ${#existing_paths[@]})); then
  confirm_replace 'Everything listed above is deleted, including its data and uploaded files.'
fi
empty_database=false
pg() { PGPASSWORD="$db_password" PGCONNECT_TIMEOUT=5 psql -X -w -h "$db_host" -p "$db_port" -U "$db_user" -d "$db_name" "$@"; }
count_objects() {
  pg -Atqc "SELECT count(*) FROM pg_class c JOIN pg_namespace n ON n.oid=c.relnamespace WHERE n.nspname NOT IN ('pg_catalog','information_schema') AND n.nspname NOT LIKE 'pg_%' AND c.relkind IN ('r','p','v','m','S')"
}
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
  existing_objects=$(count_objects)
  if [[ "$existing_objects" != 0 ]]; then
    $replace || fail 'Fresh install requires an empty dedicated PostgreSQL database. Existing data was not modified. Add --replace to empty it and install fresh, or use migration/recovery to keep it.'
    confirm_replace "Database $db_name holds $existing_objects tables and other objects; they are deleted."
    empty_database=true
    printf '[OK] PostgreSQL endpoint and authentication; %s is emptied before installing\n' "$db_name"
  else
    printf '[OK] PostgreSQL endpoint and authentication\n'
  fi
  jdbc="jdbc:postgresql://$db_host:$db_port/$db_name"; driver=org.postgresql.Driver
  if ! $replace && site_values database | grep -qxF "$jdbc"; then fail 'Another registered site uses this database; give every site its own database.'; fi
  ;;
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
remove_existing() {
  local unit account path
  removing_existing=true
  for unit in "${existing_units[@]}"; do systemctl disable --now "$unit" >/dev/null 2>&1 || true; done
  for account in "${existing_accounts[@]}"; do
    pkill -TERM -u "$account" 2>/dev/null || true
    for _ in {1..30}; do pgrep -u "$account" >/dev/null || break; sleep 1; done
    pkill -KILL -u "$account" 2>/dev/null || true
  done
  for path in "${existing_paths[@]}"; do rm -rf -- "$path"; done
  systemctl daemon-reload
  for unit in "${existing_units[@]}"; do systemctl reset-failed "$unit" >/dev/null 2>&1 || true; done
  for account in "${existing_accounts[@]}"; do
    userdel "$account" || fail "Could not remove the old $account account."
    if getent group "$account" >/dev/null; then groupdel "$account"; fi
  done
  for path in "${existing_paths[@]}"; do
    [[ ! -e "$path" && ! -L "$path" ]] || fail "Could not remove $path."
  done
  printf '[OK] Old installation removed\n'
}
if $replace; then
  ((${#existing_units[@]} + ${#existing_accounts[@]} + ${#existing_paths[@]})) && remove_existing
  port_free || fail "Loopback port $port is occupied by another program; choose another --port."
  if $empty_database; then
    # Drop what this database user owns: its schemas whole, and its tables in schemas it does not own.
    pg -q -v ON_ERROR_STOP=1 >/dev/null <<'SQL' || fail "Could not empty database $db_name."
DO $$
DECLARE r record;
BEGIN
  FOR r IN SELECT nspname FROM pg_namespace
           WHERE nspname NOT IN ('pg_catalog','information_schema') AND nspname NOT LIKE 'pg_%'
             AND pg_get_userbyid(nspowner) = current_user LOOP
    EXECUTE format('DROP SCHEMA %I CASCADE', r.nspname);
  END LOOP;
  FOR r IN SELECT n.nspname, c.relname, c.relkind FROM pg_class c JOIN pg_namespace n ON n.oid = c.relnamespace
           WHERE n.nspname NOT IN ('pg_catalog','information_schema') AND n.nspname NOT LIKE 'pg_%'
             AND c.relkind IN ('r','p','v','m','S') AND pg_get_userbyid(c.relowner) = current_user LOOP
    EXECUTE format('DROP %s IF EXISTS %I.%I CASCADE',
      CASE r.relkind WHEN 'v' THEN 'VIEW' WHEN 'm' THEN 'MATERIALIZED VIEW' WHEN 'S' THEN 'SEQUENCE' ELSE 'TABLE' END,
      r.nspname, r.relname);
  END LOOP;
  IF NOT EXISTS (SELECT 1 FROM pg_namespace WHERE nspname = 'public') THEN
    CREATE SCHEMA public;
  END IF;
END $$;
SQL
    [[ "$(count_objects)" == 0 ]] || fail "Tables owned by other database users remain in $db_name. Ask your database administrator to recreate it empty, then run the installer again."
    printf '[OK] Database %s emptied\n' "$db_name"
  fi
  removing_existing=false
fi
if ! $user_mode; then
  ! getent passwd "$account" >/dev/null || fail "The $account OS user already exists; review it manually rather than reusing an unknown account."
  [[ ! -e "/etc/systemd/system/$unit" ]] || fail "Existing $unit will not be overwritten."
  useradd --system --user-group --home-dir "$prefix" --shell /usr/sbin/nologin "$account"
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
server.port=$port
server.servlet.context-path=$context_path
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
  cat > "$entry" <<ENTRY
#!/usr/bin/env bash
# Adding a site and importing a release act for the whole server, so they run as root (with sudo);
# every other command runs as this site's own account.
case "\${1:-} \${2:-}" in
  'site add'|'release import') exec "$cli_home/venv/bin/baobab" "\$@";;
esac
exec sudo -u $account -- "$cli_home/venv/bin/python" "$cli_home/launch.py" "$prefix" "$cli_home/venv/bin/baobab" "\$@"
ENTRY
fi
chmod 755 "$cli_home" "$cli_home/launch.py" "$entry"
if ! $user_mode; then chmod -R a+rX "$cli_home"; fi
chmod 600 "$prefix/.baobab/config/"*.json "$prefix/.baobab/production.properties"
cat > "$prefix/.baobab/config/nginx-baobab.locations.conf" <<NGINX
# Baobab site "$site_name": include inside the server {} for this site's host name.
# The path is preserved for Spring, so proxy_pass has no trailing slash.
location = $context_path { return 302 $context_path/desk-ui/login; }
location = $context_path/ { return 302 $context_path/desk-ui/login; }
location = $context_path/actuator { return 404; }
location ^~ $context_path/actuator/ { return 404; }
location ^~ $context_path/ {
    proxy_pass http://127.0.0.1:$port;
    proxy_http_version 1.1;
    proxy_set_header Host \$http_host;
    proxy_set_header X-Forwarded-Host \$http_host;
    proxy_set_header X-Forwarded-Proto \$scheme;
    proxy_set_header X-Forwarded-Port \$server_port;
    proxy_set_header X-Forwarded-For \$remote_addr;
    proxy_set_header X-Real-IP \$remote_addr;
    proxy_set_header X-Forwarded-Prefix "";
    proxy_set_header Forwarded "";
    proxy_set_header Upgrade \$http_upgrade;
    proxy_set_header Connection "upgrade";
    client_max_body_size 22m;
    proxy_connect_timeout 10s;
    proxy_read_timeout 120s;
    proxy_send_timeout 120s;
    proxy_cache off;
}
NGINX
if ! $user_mode; then
  java_bin=$(readlink -f "$(command -v java)")
  created_unit=true
  cat > "/etc/systemd/system/$unit" <<EOF
[Unit]
Description=Baobab compiled runtime ($site_name)
After=network-online.target
[Service]
User=$account
Group=$account
WorkingDirectory=$prefix
ExecStart=$cli_home/venv/bin/python $cli_home/launch.py $prefix $java_bin -XX:+UseCompactObjectHeaders -Dbaobab.bootstrap.workspaceRoot=$prefix -jar $prefix/runtime/server.jar --spring.config.additional-location=file:$prefix/.baobab/production.properties --baobab.runtime.mode=live --baobab.runtime.allow-core-document-authoring=false --baobab.security.development-actor-auth-enabled=false --baobab.security.seed-demo-users=false --spring.h2.console.enabled=false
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
  cat > "$sudoers" <<SUDOERS
$account ALL=(root) NOPASSWD: /usr/bin/systemctl --no-ask-password start $unit, /usr/bin/systemctl --no-ask-password stop $unit, /usr/bin/systemctl --no-ask-password restart $unit
SUDOERS
  chmod 440 "$sudoers"
  chmod 644 "/etc/systemd/system/$unit"
  visudo -c >/dev/null || fail 'Service sudo authorization failed validation.'
  chown -R "$account:$account" "$prefix"
  chmod 750 "$prefix"
  systemctl daemon-reload
  for action in start stop restart; do
    sudo -u "$account" -- sudo -n -l -- /usr/bin/systemctl --no-ask-password "$action" "$unit" >/dev/null || fail 'Service authorization precheck failed; no interactive login will be attempted.'
  done
  "$entry" runtime configure --target "$prefix" --manager systemd --service "$unit" --service-sudo --port "$port" --context-path "$context_path"
  systemctl enable "$unit"
else
  "$entry" runtime configure --target "$prefix" --manager cli --port "$port" --context-path "$context_path"
fi
created_registration=true
# Every site's account reads the registry (baobab site list), so it must not inherit umask 077.
if $user_mode; then mkdir -p "$registry"; else install -d -m 755 /etc/baobab "$registry"; fi
python3 - "$registration" "$site_name" "$prefix" "$port" "$context_path" "$unit" "$entry" "$jdbc" "$user_mode" "$cli_home" <<'PY'
import json, sys
from pathlib import Path
path, name, prefix, port, context_path, unit, entry, database, user_mode, cli = sys.argv[1:]
Path(path).write_text(json.dumps({'name': name, 'prefix': prefix, 'port': port, 'context_path': context_path,
                                  'unit': None if user_mode == 'true' else unit, 'command': entry,
                                  'cli': cli, 'database': database}, indent=2) + '\n')
PY
chmod 644 "$registration"
"$entry" start --target "$prefix"
python3 - "http://127.0.0.1:$port$context_path/actuator/health/readiness" <<'PY'
import json,sys,time
from urllib.request import urlopen
deadline = time.monotonic() + 180
while time.monotonic() < deadline:
    try:
        with urlopen(sys.argv[1], timeout=3) as response:
            if json.load(response).get('status') == 'UP': break
    except (OSError, ValueError): pass
    time.sleep(1)
else:
    raise SystemExit('Readiness failed; inspect baobab logs before retrying.')
PY
"$entry" status --check --target "$prefix"
release_store=/var/lib/baobab/release
if ! $user_mode && [[ "$(realpath -- "$release_dir")" != "$release_store" ]]; then
  # Keep the verified release on the server: `baobab site add` and CLI updates come from it.
  install -d -m 755 /var/lib/baobab
  rm -rf -- "$release_store.pending"
  cp -R -- "$release_dir" "$release_store.pending"
  chmod -R u=rwX,go=rX "$release_store.pending"
  rm -rf -- "$release_store"
  mv -- "$release_store.pending" "$release_store"
fi
complete=true
if $replace && command -v nginx >/dev/null && grep -rqsF -- "$prefix/.baobab/config/nginx-baobab.locations.conf" /etc/nginx; then
  if nginx -t >/dev/null 2>&1 && systemctl reload nginx; then printf '[OK] Nginx reloaded\n'
  else printf 'Nginx did not reload; run sudo nginx -t to see why.\n'; fi
fi
printf '\nReady: http://127.0.0.1:%s%s/desk-ui/login\nCommands: %s status\n' "$port" "$context_path" "$(basename "$entry")"
$user_mode || printf 'Add a separate site later with: sudo baobab site add NAME --port PORT\n'
printf 'Framework installed with no custom apps. Install trusted apps separately through baobab app management.\n'
$user_mode && printf 'Add %s to PATH for this user.\n' "$(dirname "$entry")"
printf 'Nginx: include %s/.baobab/config/nginx-baobab.locations.conf inside your existing server block; nginx -t before reload. Existing Nginx settings were not changed. Use HTTPS before exposing passwords beyond loopback.\n' "$prefix"
