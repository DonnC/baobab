#!/bin/sh
# Starts Baobab. Extra arguments go to the server, for example --logging.level.com.baobab=debug.
set -eu
cd /opt/baobab
umask 027
if [ -n "${BAOBAB_DB_PASSWORD_FILE:-}" ]; then
  BAOBAB_DB_PASSWORD=$(cat "$BAOBAB_DB_PASSWORD_FILE")
  export BAOBAB_DB_PASSWORD
fi
for name in BAOBAB_DB_URL BAOBAB_DB_USER BAOBAB_DB_PASSWORD; do
  eval "value=\${$name:-}"
  [ -n "$value" ] || { echo "Set $name. See docs/operate/docker.mdx." >&2; exit 1; }
done
# Redis is on unless turned off, and in a container 127.0.0.1 is the container itself, so its address must be given.
if [ "${BAOBAB_REDIS_ENABLED:-true}" != "false" ] && [ -z "${BAOBAB_REDIS_URL:-}" ]; then
  echo "Set BAOBAB_REDIS_URL, or BAOBAB_REDIS_ENABLED=false for a single server. See docs/operate/docker.mdx." >&2
  exit 1
fi
# The image decides which apps are installed; the volume keeps the data.
cp image/installed-apps.json .baobab/
exec bin/baobab-server "$@"
