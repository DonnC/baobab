#!/usr/bin/env bash
# Builds and starts Baobab with PostgreSQL in Docker, then shows how to sign in. Run it again to apply a change.
#   scripts/docker/up.sh [--port 8090] [--apps "task my-app"]
# The choices and a generated database password are kept in .env.
set -euo pipefail
cd "$(dirname "${BASH_SOURCE[0]}")/../.."

saved() { [[ ! -f .env ]] || sed -n "s/^$1=//p" .env | tail -n 1 | tr -d '"'; }
save() {
  local others=''
  [[ ! -f .env ]] || others=$(grep -v "^$1=" .env || true)
  (umask 077; printf '%s%s="%s"\n' "${others:+$others$'\n'}" "$1" "$2" > .env)
}

while [[ $# -gt 0 ]]; do
  case "$1" in
    --port) save BAOBAB_PORT "${2:?--port needs a number}"; shift 2;;
    --apps) save BAOBAB_APPS "${2?--apps needs app names, or \"\" for none}"; shift 2;;
    *) sed -n '2,4p' "$0" | cut -c3-; exit 2;;
  esac
done

if [[ -z "$(saved BAOBAB_DB_PASSWORD)" ]]; then
  if docker volume inspect baobab_db >/dev/null 2>&1; then
    echo 'A Baobab database exists but .env has no BAOBAB_DB_PASSWORD. Put its password back, or delete the data with: docker volume rm baobab_db baobab_data' >&2
    exit 1
  fi
  save BAOBAB_DB_PASSWORD "$(od -An -N24 -tx1 /dev/urandom | tr -d ' \n')"
fi

if ! docker compose up -d --build --wait; then
  docker compose logs baobab --tail 50 || true
  exit 1
fi
port=$(saved BAOBAB_PORT)
echo
echo "Baobab is ready: http://127.0.0.1:${port:-8080}/desk-ui/login (workspace: default)"
echo 'Passwords generated at the first start:'
docker compose exec -T baobab cat .baobab/initial-passwords.txt || echo 'The file was removed; use the passwords you set.'
